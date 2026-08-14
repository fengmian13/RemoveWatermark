<script setup lang="ts">
import { ref } from 'vue'
import { parseVideo, type ParseResult } from './api/parse'

const inputText = ref('')
const loading = ref(false)
const error = ref('')
const result = ref<ParseResult | null>(null)

async function handleParse() {
  if (!inputText.value.trim()) {
    error.value = '请输入分享链接或分享文本'
    return
  }
  loading.value = true
  error.value = ''
  result.value = null
  try {
    const resp = await parseVideo(inputText.value.trim())
    if (resp.code === 200 && resp.data) {
      result.value = resp.data
    } else {
      error.value = resp.message || '解析失败'
    }
  } catch {
    error.value = '网络请求失败，请确认前端开发服务已启动'
  } finally {
    loading.value = false
  }
}

async function downloadVideo(url: string) {
  const filename = 'video.mp4'
  const href = proxyMediaUrl(url, 'video', true, filename)
  try {
    // 同源代理可用 download 属性直接触发保存，避免把整段视频读进内存
    const a = document.createElement('a')
    a.href = href
    a.download = filename
    a.click()
  } catch {
    window.open(href, '_blank')
  }
}

async function downloadImage(url: string, index: number) {
  const href = proxyImageUrl(toOriginalImageUrl(url), true, `image_${index + 1}.jpg`)
  try {
    const res = await fetch(href)
    if (!res.ok) {
      throw new Error(`download failed: ${res.status}`)
    }
    const blob = await res.blob()
    const ext = extFromContentType(blob.type) || 'jpg'
    const objectUrl = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = objectUrl
    a.download = `image_${index + 1}.${ext}`
    a.click()
    URL.revokeObjectURL(objectUrl)
  } catch {
    window.open(href, '_blank')
  }
}

function extFromContentType(contentType: string) {
  if (!contentType) return null
  if (contentType.includes('jpeg') || contentType.includes('jpg')) return 'jpg'
  if (contentType.includes('png')) return 'png'
  if (contentType.includes('webp')) return 'webp'
  if (contentType.includes('gif')) return 'gif'
  return null
}

/** 界面预览可走压缩图；下载尽量用无处理地址（小红书 ci 原图） */
function toPreviewImageUrl(url: string) {
  if (!url.includes('ci.xiaohongshu.com/')) return url
  const base = url.split('?')[0]
  return `${base}?imageView2/2/w/1080/format/jpg`
}

function toOriginalImageUrl(url: string) {
  // 小红书：去掉 imageView2 得到原图
  if (url.includes('ci.xiaohongshu.com/')) {
    return url.split('?')[0]
  }
  // 抖音：公开接口无水印图多为 tplv-dy-aweme-images:q75（分辨率已是源尺寸，但有质量压缩）
  // download_url_list 虽常标 原分辨率，但带 tplv-dy-water 水印，故下载仍用 url_list 无水印链
  return url
}

function needsMediaProxy(url: string) {
  return /douyin|douyinvod|douyinpic|iesdouyin|snssdk|byteimg|ibyteimg|pstatp|byteicdn|tiktokcdn|xhscdn|xiaohongshu/i.test(url)
}

function proxyMediaUrl(
  url: string,
  kind: 'image' | 'video' = 'image',
  download = false,
  filename?: string,
) {
  if (!needsMediaProxy(url)) {
    return url
  }
  const path = kind === 'video' ? '/api/proxy/video' : '/api/proxy/image'
  let href = `${path}?url=${encodeURIComponent(url)}`
  if (download) {
    href += `&download=true&filename=${encodeURIComponent(filename || (kind === 'video' ? 'video.mp4' : 'image.jpg'))}`
  }
  return href
}

function proxyImageUrl(url: string, download = false, filename?: string) {
  return proxyMediaUrl(url, 'image', download, filename)
}

function proxyVideoUrl(url: string) {
  return proxyMediaUrl(url, 'video')
}
</script>

<template>
  <div class="container">
    <header class="header">
      <h1>去水印解析工具</h1>
      <p>支持抖音、小红书、快手等平台视频/图集解析</p>
    </header>

    <section class="input-section">
      <textarea
        v-model="inputText"
        placeholder="粘贴分享链接或分享文本，例如：&#10;7.43 复制打开抖音，看看【xxx】的作品 https://v.douyin.com/xxxxx/"
        rows="5"
      />
      <button class="parse-btn" :disabled="loading" @click="handleParse">
        {{ loading ? '解析中...' : '开始解析' }}
      </button>
    </section>

    <p v-if="error" class="error-msg">{{ error }}</p>

    <section v-if="result" class="result-section">
      <div class="result-header">
        <div class="author">
          <span class="label">作者</span>
          <span class="value">{{ result.nickName }}</span>
        </div>
        <div class="type-badge" :class="result.type === 1 ? 'video' : 'gallery'">
          {{ result.type === 1 ? '视频' : '图集' }}
        </div>
      </div>

      <p v-if="result.title" class="title">{{ result.title }}</p>

      <div v-if="result.type === 1 && result.videoUrl" class="video-wrap">
        <video :src="proxyVideoUrl(result.videoUrl)" controls playsinline preload="metadata" />
        <button class="download-btn" @click="downloadVideo(result.videoUrl!)">
          下载视频
        </button>
      </div>

      <div v-if="result.type === 2 && result.imageList?.length" class="gallery">
        <div v-for="(img, idx) in result.imageList" :key="idx" class="gallery-item">
          <img :src="proxyImageUrl(toPreviewImageUrl(img))" :alt="`图片 ${idx + 1}`" loading="lazy" />
          <button class="download-btn small" @click="downloadImage(img, idx)">
            下载无水印
          </button>
        </div>
      </div>
    </section>

    <footer class="footer">
      <span>仅供学习交流使用，请勿用于商业用途</span>
    </footer>
  </div>
</template>

<style scoped>
.container {
  width: 100%;
  max-width: 720px;
  background: #fff;
  border-radius: 16px;
  box-shadow: 0 20px 60px rgba(0, 0, 0, 0.15);
  padding: 32px;
}

.header {
  text-align: center;
  margin-bottom: 28px;
}

.header h1 {
  font-size: 28px;
  font-weight: 700;
  color: #1a1a2e;
  margin-bottom: 8px;
}

.header p {
  font-size: 14px;
  color: #888;
}

.input-section textarea {
  width: 100%;
  padding: 14px 16px;
  border: 2px solid #e8e8ef;
  border-radius: 10px;
  font-size: 14px;
  line-height: 1.6;
  resize: vertical;
  transition: border-color 0.2s;
  font-family: inherit;
}

.input-section textarea:focus {
  outline: none;
  border-color: #667eea;
}

.parse-btn {
  width: 100%;
  margin-top: 14px;
  padding: 14px;
  background: linear-gradient(135deg, #667eea, #764ba2);
  color: #fff;
  border: none;
  border-radius: 10px;
  font-size: 16px;
  font-weight: 600;
  cursor: pointer;
  transition: opacity 0.2s, transform 0.1s;
}

.parse-btn:hover:not(:disabled) {
  opacity: 0.92;
}

.parse-btn:active:not(:disabled) {
  transform: scale(0.98);
}

.parse-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.error-msg {
  margin-top: 16px;
  padding: 12px 16px;
  background: #fff0f0;
  color: #e53935;
  border-radius: 8px;
  font-size: 14px;
  text-align: center;
}

.result-section {
  margin-top: 24px;
  padding-top: 24px;
  border-top: 1px solid #f0f0f5;
}

.result-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.author .label {
  font-size: 12px;
  color: #aaa;
  margin-right: 6px;
}

.author .value {
  font-size: 15px;
  font-weight: 600;
  color: #333;
}

.type-badge {
  padding: 4px 12px;
  border-radius: 20px;
  font-size: 12px;
  font-weight: 600;
}

.type-badge.video {
  background: #e8f5e9;
  color: #2e7d32;
}

.type-badge.gallery {
  background: #e3f2fd;
  color: #1565c0;
}

.title {
  font-size: 14px;
  color: #555;
  line-height: 1.6;
  margin-bottom: 16px;
}

.video-wrap {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.video-wrap video {
  width: 100%;
  border-radius: 10px;
  background: #000;
}

.gallery {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(160px, 1fr));
  gap: 12px;
}

.gallery-item {
  position: relative;
  border-radius: 8px;
  overflow: hidden;
  background: #f5f5f5;
}

.gallery-item img {
  width: 100%;
  aspect-ratio: 1;
  object-fit: cover;
  display: block;
}

.download-btn {
  padding: 10px 20px;
  background: #667eea;
  color: #fff;
  border: none;
  border-radius: 8px;
  font-size: 14px;
  cursor: pointer;
  transition: background 0.2s;
}

.download-btn:hover {
  background: #5a6fd6;
}

.download-btn.small {
  position: absolute;
  bottom: 8px;
  right: 8px;
  padding: 4px 10px;
  font-size: 12px;
  opacity: 0.9;
}

.footer {
  margin-top: 28px;
  text-align: center;
  font-size: 12px;
  color: #bbb;
}
</style>
