// 分块上传四段协议(与 server/upload.go 契约对应):init / chunk / status / complete / abort。
import { api } from '../client'

export interface UploadInitResult {
  uploadId: string
  received: number
  chunkSize: number
}

export interface UploadStatus {
  received: number
  size: number
  chunkSize: number
  done: boolean
}

export function uploadInit(vpath: string, name: string, size: number): Promise<UploadInitResult> {
  return api('/api/upload/init', { method: 'POST', body: { vpath, name, size } })
}

export function uploadStatus(id: string): Promise<UploadStatus> {
  return api(`/api/upload/status?id=${encodeURIComponent(id)}`)
}

/** 追加一个分块:query 带 id 与 offset,body 为原始字节。 */
export function uploadChunk(
  id: string,
  offset: number,
  blob: Blob,
  signal?: AbortSignal,
): Promise<{ received: number }> {
  return api(`/api/upload/chunk?id=${encodeURIComponent(id)}&offset=${offset}`, {
    method: 'POST',
    rawBody: blob,
    signal,
  })
}

export function uploadComplete(uploadId: string): Promise<{ vpath: string; name: string }> {
  return api('/api/upload/complete', { method: 'POST', body: { uploadId } })
}

export function uploadAbort(uploadId: string): Promise<{ ok: boolean }> {
  return api('/api/upload/abort', { method: 'POST', body: { uploadId } })
}

/** 服务端固定分块大小:5 MiB。 */
export const CHUNK_SIZE = 5 << 20
