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
  data: T | null
}
