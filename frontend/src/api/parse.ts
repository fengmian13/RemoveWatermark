export interface ParseResult {
  title: string
  nickName: string
  type: 1 | 2
  videoUrl?: string
  imageList?: string[]
}

export interface ApiResponse<T> {
  code: number
  message: string
  data: T
}

export async function parseVideo(text: string): Promise<ApiResponse<ParseResult>> {
  const res = await fetch('/api/parse', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ text }),
  })
  return res.json()
}
