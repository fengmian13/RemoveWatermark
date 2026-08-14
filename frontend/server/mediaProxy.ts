const MOBILE_UA =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 ' +
  '(KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1'

const VIDEO_ALLOWED = [
  'douyinvod.com',
  'douyin.com',
  'douyinpic.com',
  'iesdouyin.com',
  'snssdk.com',
  'byteimg.com',
  'ibyteimg.com',
  'pstatp.com',
  'byteicdn.com',
  'tiktokcdn.com',
  'xhscdn.com',
  'xiaohongshu.com',
  'kuaishou.com',
  'yximgs.com',
]

const IMAGE_ALLOWED = [
  'xiaohongshu.com',
  'xhscdn.com',
  'douyinpic.com',
  'douyin.com',
  'byteimg.com',
  'ibyteimg.com',
  'snssdk.com',
  'yximgs.com',
  'kuaishou.com',
]

function isAllowedHost(url: string, allowed: string[]): boolean {
  try {
    const normalized = url.startsWith('//') ? `https:${url}` : url
    const host = new URL(normalized).hostname.toLowerCase()
    return allowed.some((part) => host.includes(part))
  } catch {
    return false
  }
}

function normalizeUrl(url: string): string {
  if (url.startsWith('//')) return `https:${url}`
  if (url.startsWith('http://')) return `https://${url.slice(7)}`
  return url
}

function resolveReferer(target: string, kind: 'image' | 'video'): string {
  try {
    const host = new URL(target).hostname
    if (host.includes('xiaohongshu') || host.includes('xhscdn')) {
      return 'https://www.xiaohongshu.com/'
    }
    if (host.includes('kuaishou') || host.includes('yximgs')) {
      return 'https://www.kuaishou.com/'
    }
  } catch {
    /* ignore */
  }
  return kind === 'image' ? 'https://www.xiaohongshu.com/' : 'https://www.douyin.com/'
}

function resolveOrigin(referer: string): string {
  return referer.replace(/\/$/, '')
}

async function fetchUpstream(
  target: string,
  kind: 'image' | 'video',
  range?: string | null,
): Promise<Response> {
  const referer = resolveReferer(target, kind)
  const headers: Record<string, string> = {
    'User-Agent': MOBILE_UA,
    Referer: referer,
    Origin: resolveOrigin(referer),
    Accept:
      kind === 'image'
        ? 'image/avif,image/webp,image/apng,image/*,*/*;q=0.8'
        : '*/*',
  }
  if (range) headers.Range = range

  let res = await fetch(target, { headers, redirect: 'manual' })
  if ([301, 302, 303, 307, 308].includes(res.status)) {
    const location = res.headers.get('Location')
    if (!location || !isAllowedHost(location, kind === 'video' ? VIDEO_ALLOWED : IMAGE_ALLOWED)) {
      return res
    }
    res = await fetch(normalizeUrl(location), { headers, redirect: 'follow' })
  }
  return res
}

function pipeHeaders(
  upstream: Response,
  download: boolean,
  filename: string | undefined,
  kind: 'image' | 'video',
): Headers {
  const headers = new Headers()
  let contentType = upstream.headers.get('content-type') || ''
  if (!contentType || contentType.includes('text/html') || contentType.includes('octet-stream')) {
    contentType = kind === 'video' ? 'video/mp4' : 'image/jpeg'
  }
  headers.set('Content-Type', contentType)
  headers.set('Cache-Control', kind === 'video' ? 'public, max-age=3600' : 'public, max-age=86400')

  if (kind === 'video') {
    headers.set('Accept-Ranges', 'bytes')
    headers.set('Access-Control-Expose-Headers', 'Content-Length,Content-Range,Accept-Ranges')
    const contentLength = upstream.headers.get('content-length')
    if (contentLength) headers.set('Content-Length', contentLength)
    const contentRange = upstream.headers.get('content-range')
    if (contentRange) headers.set('Content-Range', contentRange)
  }

  if (download) {
    const name = filename || (kind === 'video' ? 'video.mp4' : 'image.jpg')
    headers.set('Content-Disposition', `attachment; filename="${name.replace(/"/g, '')}"`)
  }
  return headers
}

export async function handleImageProxy(url: URL): Promise<Response> {
  const targetRaw = url.searchParams.get('url') || ''
  const download = url.searchParams.get('download') === 'true'
  const filename = url.searchParams.get('filename') || undefined

  if (!targetRaw || !isAllowedHost(targetRaw, IMAGE_ALLOWED)) {
    return new Response(null, { status: 400 })
  }

  try {
    const target = normalizeUrl(targetRaw)
    const upstream = await fetchUpstream(target, 'image')
    if (!upstream.ok) {
      return new Response(null, { status: upstream.status })
    }
    const body = Buffer.from(await upstream.arrayBuffer())
    return new Response(body, {
      status: 200,
      headers: pipeHeaders(upstream, download, filename, 'image'),
    })
  } catch (e) {
    console.error('图片代理失败:', targetRaw, e)
    return new Response(null, { status: 500 })
  }
}

export async function handleVideoProxy(
  url: URL,
  request: Request,
): Promise<Response> {
  const targetRaw = url.searchParams.get('url') || ''
  const download = url.searchParams.get('download') === 'true'
  const filename = url.searchParams.get('filename') || undefined

  if (!targetRaw || !isAllowedHost(targetRaw, VIDEO_ALLOWED)) {
    return new Response(null, { status: 400 })
  }

  try {
    const target = normalizeUrl(targetRaw)
    const range = request.headers.get('Range')
    const upstream = await fetchUpstream(target, 'video', range)
    if (upstream.status !== 200 && upstream.status !== 206) {
      return new Response(null, { status: upstream.status })
    }
    return new Response(upstream.body, {
      status: upstream.status,
      headers: pipeHeaders(upstream, download, filename, 'video'),
    })
  } catch (e) {
    console.error('视频代理失败:', targetRaw, e)
    return new Response(null, { status: 500 })
  }
}

export { isAllowedHost, normalizeUrl }
