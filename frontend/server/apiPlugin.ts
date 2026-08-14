import type { Plugin, Connect } from 'vite'
import { parseVideo } from './parseVideo'
import { handleImageProxy, handleVideoProxy } from './mediaProxy'
import type { ApiResponse, ParseResult } from './types'

function readBody(req: Connect.IncomingMessage): Promise<string> {
  return new Promise((resolve, reject) => {
    const chunks: Buffer[] = []
    req.on('data', (chunk: Buffer) => chunks.push(chunk))
    req.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')))
    req.on('error', reject)
  })
}

function sendJson(res: Connect.ServerResponse, status: number, data: unknown) {
  res.statusCode = status
  res.setHeader('Content-Type', 'application/json; charset=utf-8')
  res.end(JSON.stringify(data))
}

async function webResponseToNode(
  webRes: Response,
  res: Connect.ServerResponse,
) {
  res.statusCode = webRes.status
  webRes.headers.forEach((value, key) => {
    // Node forbids setting hop-by-hop / auto headers in some cases
    if (key.toLowerCase() === 'transfer-encoding') return
    res.setHeader(key, value)
  })
  if (!webRes.body) {
    res.end()
    return
  }
  const buf = Buffer.from(await webRes.arrayBuffer())
  res.end(buf)
}

function createApiMiddleware(): Connect.NextHandleFunction {
  return async (req, res, next) => {
    try {
      const host = req.headers.host || 'localhost'
      const url = new URL(req.url || '/', `http://${host}`)

      if (url.pathname === '/api/health' && req.method === 'GET') {
        sendJson(res, 200, { status: 'ok' })
        return
      }

      if (url.pathname === '/api/parse' && req.method === 'POST') {
        const raw = await readBody(req)
        let text = ''
        try {
          const body = JSON.parse(raw) as { text?: string }
          text = (body.text || '').trim()
        } catch {
          sendJson(res, 400, {
            code: 400,
            message: '无效的请求体',
            data: null,
          } satisfies ApiResponse<ParseResult>)
          return
        }

        if (!text) {
          sendJson(res, 400, {
            code: 400,
            message: '请输入分享链接或分享文本',
            data: null,
          } satisfies ApiResponse<ParseResult>)
          return
        }

        const data = await parseVideo(text)
        if (!data) {
          sendJson(res, 200, {
            code: 500,
            message: '解析失败，请检查链接是否有效',
            data: null,
          } satisfies ApiResponse<ParseResult>)
          return
        }

        sendJson(res, 200, {
          code: 200,
          message: 'success',
          data,
        } satisfies ApiResponse<ParseResult>)
        return
      }

      if (url.pathname === '/api/proxy/image' && req.method === 'GET') {
        const webRes = await handleImageProxy(url)
        await webResponseToNode(webRes, res)
        return
      }

      if (url.pathname === '/api/proxy/video' && req.method === 'GET') {
        const headers = new Headers()
        for (const [k, v] of Object.entries(req.headers)) {
          if (typeof v === 'string') headers.set(k, v)
          else if (Array.isArray(v)) headers.set(k, v.join(', '))
        }
        const webReq = new Request(url.toString(), { method: 'GET', headers })
        const webRes = await handleVideoProxy(url, webReq)
        await webResponseToNode(webRes, res)
        return
      }

      next()
    } catch (e) {
      console.error('API middleware error', e)
      if (!res.headersSent) {
        sendJson(res, 500, {
          code: 500,
          message: '服务器内部错误',
          data: null,
        })
      }
    }
  }
}

/**
 * 将解析与媒体代理挂到 Vite dev / preview 服务上，无需独立 Java 后端。
 * 浏览器仍无法直连平台（CORS），由 Node 侧代发请求。
 */
export function apiPlugin(): Plugin {
  return {
    name: 'remove-watermark-api',
    configureServer(server) {
      server.middlewares.use(createApiMiddleware())
    },
    configurePreviewServer(server) {
      server.middlewares.use(createApiMiddleware())
    },
  }
}
