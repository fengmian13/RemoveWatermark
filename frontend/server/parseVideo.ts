import type { ParseResult } from './types'

const MOBILE_UA =
  'Mozilla/5.0 (iPhone; CPU iPhone OS 16_6 like Mac OS X) AppleWebKit/605.1.15 ' +
  '(KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1'

const DESKTOP_UA =
  'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) ' +
  'Chrome/122.0.0.0 Safari/537.36'

type Json = Record<string, unknown>

export async function parseVideo(txt: string): Promise<ParseResult | null> {
  try {
    const url = extractUrl(txt)
    if (!url) return null

    const resolved = await resolveFinalUrl(url)
    let redirectUrl = resolved.url || url
    redirectUrl = normalizeDouyinShareUrl(redirectUrl)

    const page = await fetchHtml(redirectUrl, resolved.cookie)
    const html = page?.html ?? null
    const cookie = mergeCookie(resolved.cookie, page?.cookie || '')

    const resp: Json = {}
    if (html) {
      const scripts = html.match(/<script[^>]*>([\s\S]*?)<\/script>/gi) || []
      for (const scriptTag of scripts) {
        const content = scriptTag.replace(/^<script[^>]*>/i, '').replace(/<\/script>$/i, '')
        if (content.includes('window._ROUTER_DATA')) {
          parseRouterData(content, resp)
        } else if (content.includes('window.__INITIAL_STATE__')) {
          parseInitialState(content, resp)
        } else if (content.includes('window.INIT_STATE')) {
          parseInitState(content, resp)
        }
      }
    }

    // 抖音分享页 SSR 已不再内嵌 videoInfoRes，改走 web detail 接口兜底
    if (Object.keys(resp).length === 0) {
      const awemeId = extractAwemeId(redirectUrl) || extractAwemeId(url)
      if (awemeId) {
        await fetchDouyinAwemeDetail(awemeId, cookie, resp)
      }
    }

    if (Object.keys(resp).length === 0) return null
    return toParseResult(resp)
  } catch (e) {
    console.error('解析失败', e)
    return null
  }
}

function cookieFromResponse(res: Response): string {
  const anyHeaders = res.headers as Headers & { getSetCookie?: () => string[] }
  const list = anyHeaders.getSetCookie?.() || []
  return list.map((c) => c.split(';')[0]).filter(Boolean).join('; ')
}

function mergeCookie(...parts: string[]): string {
  const map = new Map<string, string>()
  for (const part of parts) {
    if (!part) continue
    for (const item of part.split(';')) {
      const trimmed = item.trim()
      if (!trimmed || !trimmed.includes('=')) continue
      const eq = trimmed.indexOf('=')
      map.set(trimmed.slice(0, eq), trimmed.slice(eq + 1))
    }
  }
  return [...map.entries()].map(([k, v]) => `${k}=${v}`).join('; ')
}

async function fetchHtml(
  url: string,
  cookie = '',
): Promise<{ html: string; cookie: string } | null> {
  const headers: Record<string, string> = {
    'User-Agent': MOBILE_UA,
    Accept: 'text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8',
  }
  if (cookie) headers.Cookie = cookie
  const res = await fetch(url, { headers, redirect: 'follow' })
  if (!res.ok) return null
  return {
    html: await res.text(),
    cookie: cookieFromResponse(res),
  }
}

function extractAwemeId(url: string): string | null {
  if (!url) return null
  const patterns = [
    /\/share\/(?:video|note|slides)\/(\d+)/i,
    /\/(?:video|note)\/(\d+)/i,
    /[?&](?:modal_id|aweme_id|item_ids)=(\d+)/i,
  ]
  for (const re of patterns) {
    const m = url.match(re)
    if (m) return m[1]
  }
  return null
}

/**
 * 抖音 PC web 详情接口：分享页去掉 SSR 作品数据后的兜底方案。
 * 需要先访问分享页拿到 ttwid 等 cookie。
 */
async function fetchDouyinAwemeDetail(
  awemeId: string,
  cookie: string,
  respJson: Json,
): Promise<void> {
  const api =
    'https://www.douyin.com/aweme/v1/web/aweme/detail/' +
    `?device_platform=webapp&aid=6383&channel=channel_pc_web&aweme_id=${awemeId}`
  const res = await fetch(api, {
    headers: {
      'User-Agent': DESKTOP_UA,
      Referer: 'https://www.douyin.com/',
      Accept: 'application/json, text/plain, */*',
      ...(cookie ? { Cookie: cookie } : {}),
    },
  })
  if (!res.ok) return
  const text = await res.text()
  if (!text) return
  let data: Json
  try {
    data = JSON.parse(text) as Json
  } catch {
    return
  }
  const detail = data.aweme_detail as Json | undefined
  if (!detail) return
  if (isDouyinImagePost(detail)) {
    populateDouyinImageResponse(detail, respJson)
  } else {
    populateVideoResponse(detail, respJson)
  }
}

function toParseResult(json: Json): ParseResult {
  return {
    title: String(json.title ?? ''),
    nickName: String(json.nickName ?? ''),
    type: (json.type as 1 | 2) ?? 1,
    videoUrl: json.videoUrl ? String(json.videoUrl) : undefined,
    imageList: Array.isArray(json.imageList)
      ? (json.imageList as unknown[]).map(String)
      : undefined,
  }
}

function extractUrl(msg: string): string | null {
  const matcher = msg.match(/(https?:\/\/[\w./?%&=#~+:\-]+)/)
  if (!matcher) return null
  let url = matcher[1]
  while (
    url.length > 0 &&
    !/[a-zA-Z0-9/]/.test(url[url.length - 1])
  ) {
    url = url.slice(0, -1)
  }
  return url
}

function normalizeDouyinShareUrl(url: string): string {
  if (!url) return url
  const slides = url.match(
    /(?:https?:\/\/)?(?:www\.)?(?:iesdouyin|douyin)\.com\/share\/slides\/(\d+)/i,
  )
  if (slides) {
    return `https://www.iesdouyin.com/share/video/${slides[1]}/`
  }
  if (url.includes('/share/slides/')) {
    const idMatcher = url.match(/\/share\/slides\/(\d+)/)
    if (idMatcher) {
      return `https://www.iesdouyin.com/share/video/${idMatcher[1]}/`
    }
  }
  return url
}

async function resolveFinalUrl(
  startUrl: string,
): Promise<{ url: string | null; cookie: string }> {
  let current = startUrl
  let cookie = ''
  for (let i = 0; i < 5; i++) {
    const next = await getRedirectUrl(current)
    cookie = mergeCookie(cookie, next.cookie)
    if (!next.location) {
      return { url: current, cookie }
    }
    if (next.location.startsWith('/')) {
      try {
        current = new URL(next.location, current).toString()
      } catch {
        return { url: current, cookie }
      }
    } else {
      current = next.location
    }
  }
  return { url: current, cookie }
}

async function getRedirectUrl(
  redirectUrl: string,
): Promise<{ location: string | null; cookie: string }> {
  try {
    const res = await fetch(redirectUrl, {
      method: 'GET',
      redirect: 'manual',
      headers: { 'User-Agent': MOBILE_UA },
    })
    const cookie = cookieFromResponse(res)
    if ([301, 302, 303, 307, 308].includes(res.status)) {
      return { location: res.headers.get('Location'), cookie }
    }
    return { location: null, cookie }
  } catch (e) {
    console.error('获取重定向失败', e)
  }
  return { location: null, cookie: '' }
}

function extractJsonData(scriptContent: string): string {
  return scriptContent.slice(
    scriptContent.indexOf('{'),
    scriptContent.lastIndexOf('}') + 1,
  )
}

function parseRouterData(scriptContent: string, respJson: Json) {
  const jsonData = extractJsonData(scriptContent)
  const jsonObject = JSON.parse(jsonData) as Json
  const loaderDataJson = jsonObject.loaderData as Json | undefined
  if (loaderDataJson) {
    parsePageInfo(loaderDataJson, respJson)
  }
}

function parsePageInfo(loaderDataJson: Json, respJson: Json) {
  const pageInfoJson = loaderDataJson['video_(id)/page'] as Json | undefined
  const notePageInfoJson = loaderDataJson['note_(id)/page'] as Json | undefined
  if (pageInfoJson) {
    parseVideoInfo(pageInfoJson, respJson)
  } else if (notePageInfoJson) {
    parseNoteInfo(notePageInfoJson, respJson)
  }
}

function parseVideoInfo(pageInfoJson: Json, respJson: Json) {
  const videoInfoRes = pageInfoJson.videoInfoRes as Json | undefined
  if (!videoInfoRes) return
  const itemList = (videoInfoRes.item_list as Json[])?.[0]
  if (!itemList) return
  if (isDouyinImagePost(itemList)) {
    populateDouyinImageResponse(itemList, respJson)
  } else {
    populateVideoResponse(itemList, respJson)
  }
}

function isDouyinImagePost(itemList: Json): boolean {
  const images = itemList.images as unknown[] | undefined
  if (images && images.length > 0) return true
  if (itemList.is_slides === true || itemList.is_slides === 1) return true
  const awemeType = itemList.aweme_type as number | undefined
  return awemeType === 2 || awemeType === 68 || awemeType === 150
}

function populateDouyinImageResponse(itemList: Json, respJson: Json) {
  const desc = String(itemList.desc ?? '')
  const nickName = String((itemList.author as Json)?.nickname ?? '')
  const jsonArray = (itemList.images as Json[]) || []
  const imageList: string[] = []
  for (const imageJson of jsonArray) {
    const url = pickDouyinImageUrl(imageJson)
    if (url) imageList.push(url)
  }
  respJson.title = desc
  respJson.nickName = nickName
  respJson.type = 2
  respJson.imageList = imageList
}

function pickDouyinImageUrl(imageJson: Json): string | null {
  // 优先无水印预览/原图；download_url_list 常带 tplv-dy-water 水印
  const fromUrlList = pickBestFromUrlList(imageJson.url_list as string[] | undefined)
  if (fromUrlList) return fromUrlList
  return pickBestFromUrlList(imageJson.download_url_list as string[] | undefined)
}

function pickBestFromUrlList(urlList: string[] | undefined): string | null {
  if (!urlList || urlList.length === 0) return null
  let fallback: string | null = null
  let webp: string | null = null
  for (const raw of urlList) {
    const url = normalizeUrl(raw)
    if (!url) continue
    const lower = url.toLowerCase()
    if (
      lower.includes('-water:') ||
      lower.includes('tplv-dy-lqen-new-water') ||
      lower.includes('tplv-dy-water')
    ) {
      continue
    }
    if (!fallback) fallback = url
    if (lower.includes('.jpeg') || lower.includes('.jpg')) return url
    if (!webp && lower.includes('.webp')) webp = url
  }
  return webp || fallback
}

function populateVideoResponse(itemList: Json, respJson: Json) {
  const desc = String(itemList.desc ?? '')
  const nickName = String((itemList.author as Json)?.nickname ?? '')
  const video = itemList.video as Json | undefined
  let videoUrl = ''

  const bitRates = video?.bit_rate as Json[] | undefined
  if (bitRates && bitRates.length > 0) {
    const best = bitRates[0]
    const playAddr = best.play_addr as Json | undefined
    const urlList = playAddr?.url_list as string[] | undefined
    if (urlList?.[0]) videoUrl = String(urlList[0])
  }

  if (!videoUrl) {
    const playAddr = video?.play_addr as Json | undefined
    const urlList = playAddr?.url_list as string[] | undefined
    videoUrl = String(urlList?.[0] ?? '')
  }

  // 图集背景音乐常为 mp3，不能当视频
  if (/\.mp3(\?|$)/i.test(videoUrl)) {
    return
  }

  videoUrl = videoUrl.replace('playwm', 'play').replace('720p', '1080p')
  if (!videoUrl) return

  respJson.title = desc
  respJson.nickName = nickName
  respJson.type = 1
  respJson.videoUrl = videoUrl
}

function parseNoteInfo(notePageInfoJson: Json, respJson: Json) {
  const videoInfoRes = notePageInfoJson.videoInfoRes as Json | undefined
  const itemList = (videoInfoRes?.item_list as Json[] | undefined)?.[0]
  if (!itemList) return
  populateDouyinImageResponse(itemList, respJson)
}

function parseInitialState(scriptContent: string, respJson: Json) {
  const jsonData = extractJsonData(scriptContent).replace(/undefined/g, '"undefined"')
  const jsonObject = JSON.parse(jsonData) as Json
  const noteData = jsonObject.noteData as Json
  const data = noteData.data as Json
  const noteDataJson = data.noteData as Json
  const desc = String(noteDataJson.desc ?? '')
  const type = String(noteDataJson.type ?? '')
  const nickName = String((noteDataJson.user as Json)?.nickName ?? '')

  if (type === 'video') {
    const video = noteDataJson.video as Json
    const media = video.media as Json
    const stream = media.stream as Json
    const h265 = stream.h265 as Json[]
    const videoUrl = String(h265[0]?.masterUrl ?? '')
    respJson.title = desc
    respJson.nickName = nickName
    respJson.type = 1
    respJson.videoUrl = videoUrl
  } else {
    const jsonArray = (noteDataJson.imageList as Json[]) || []
    const imageList: string[] = []
    parseXhsImageList(jsonArray, imageList)
    respJson.title = desc
    respJson.nickName = nickName
    respJson.type = 2
    respJson.imageList = imageList
  }
}

function parseXhsImageList(jsonArray: Json[], imageList: string[]) {
  for (const imageJson of jsonArray) {
    let url: string | null = null
    const stream = imageJson.stream as Json | undefined
    if (stream && Object.keys(stream).length > 0) {
      const h264 = stream.h264 as Json[] | undefined
      url = h264?.[0] ? String(h264[0].masterUrl ?? '') : null
    }
    if (!url) {
      url = buildXhsImageUrl(imageJson)
    }
    if (url) imageList.push(url)
  }
}

function buildXhsImageUrl(imageJson: Json): string | null {
  const fileId = firstNonBlank(
    imageJson.traceId as string | undefined,
    imageJson.fileId as string | undefined,
    extractXhsFileId(imageJson.urlDefault as string | undefined),
    extractXhsFileId(imageJson.url as string | undefined),
  )
  if (fileId) {
    return `https://ci.xiaohongshu.com/${fileId}`
  }
  const urlDefault = imageJson.urlDefault as string | undefined
  if (urlDefault) return normalizeUrl(urlDefault)
  const url = imageJson.url as string | undefined
  return url ? normalizeUrl(url) : null
}

function extractXhsFileId(url: string | undefined): string | null {
  if (!url) return null
  const matcher = url.match(/\/(1040[a-zA-Z0-9]+)(?:!|\?|$)/)
  return matcher ? matcher[1] : null
}

function firstNonBlank(...values: (string | null | undefined)[]): string | null {
  for (const value of values) {
    if (value && value.trim()) return value
  }
  return null
}

function normalizeUrl(url: string): string {
  if (url.startsWith('//')) return `https:${url}`
  if (url.startsWith('http://')) return `https://${url.slice(7)}`
  return url
}

function parseInitState(scriptContent: string, respJson: Json) {
  const jsonData = extractJsonData(scriptContent)
  const jsonObject = JSON.parse(jsonData) as Json
  const prefix = 'tusjoh.0sftu0xe0vhI6Bqq0qipup0tjnqmf0jogp@lqo'
  const object = findJSONObjectByPrefix(jsonObject, prefix)
  if (!object) return

  const photo = object.photo as Json
  const userName = String(photo.userName ?? '')
  const caption = String(photo.caption ?? '')
  const jsonArray = (photo.mainMvUrls as Json[]) || []

  if (jsonArray.length > 0) {
    const videoUrl = String(jsonArray[0].url ?? '')
    respJson.title = caption
    respJson.nickName = userName
    respJson.type = 1
    respJson.videoUrl = videoUrl
  } else {
    parseAtlasPhoto(photo, respJson, caption, userName)
  }
}

function parseAtlasPhoto(photo: Json, respJson: Json, caption: string, userName: string) {
  const atlasJson = (photo.ext_params as Json).atlas as Json
  const http = String((atlasJson.cdn as unknown[])[0] ?? '')
  const list = (atlasJson.list as unknown[]) || []
  const imageList = list.map((o) => `https://${http}${o}`)
  respJson.title = caption
  respJson.nickName = userName
  respJson.type = 2
  respJson.imageList = imageList
}

function findJSONObjectByPrefix(jsonObject: Json, prefix: string): Json | null {
  for (const [key, value] of Object.entries(jsonObject)) {
    if (key.startsWith(prefix) && value && typeof value === 'object') {
      return value as Json
    }
  }
  return null
}
