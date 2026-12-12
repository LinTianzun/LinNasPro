// 合集封面:上传到「封面专用目录」,只把返回的虚拟路径记到合集上。
// 封面图片不进合集条目——合集内容永远只由用户显式添加的文件 / 文件夹组成。
import { mkdir, ls } from '@/api/modules/files'
import { CHUNK_SIZE, uploadComplete, uploadChunk, uploadInit } from '@/api/modules/upload'

/** 封面统一落在这个目录(相对存储库根),避免和用户自己的目录混在一起。 */
export const COVER_DIR_NAME = '合集封面'

/** 取存储库根下的封面目录,不存在就建;返回可直接作为 uploadInit 的目录 vpath。 */
async function ensureCoverDir(libVPath: string): Promise<string> {
  const dir = `${libVPath}/${COVER_DIR_NAME}`
  const parent = libVPath.replace(/\/+$/, '')
  try {
    const r = await ls(parent)
    if (r.entries.some((e) => e.isDir && e.name === COVER_DIR_NAME)) return dir
  } catch {
    // 列表失败时仍然尝试建目录:真正的错误由 mkdir / 上传暴露。
  }
  try {
    await mkdir(dir)
  } catch {
    // 已存在(并发上传)时忽略。
  }
  return dir
}

/** 分块上传一张封面图,返回其 vpath。 */
export async function uploadCoverImage(libVPath: string, file: File): Promise<string> {
  const dir = await ensureCoverDir(libVPath)
  const init = await uploadInit(dir, file.name, file.size)
  let offset = 0
  while (offset < file.size) {
    const blob = file.slice(offset, Math.min(offset + CHUNK_SIZE, file.size))
    const r = await uploadChunk(init.uploadId, offset, blob)
    // 服务端可能已经收到更多(断点续传),以它为准,避免重复写入。
    offset = r.received > offset ? r.received : offset + blob.size
  }
  const done = await uploadComplete(init.uploadId)
  return done.vpath
}
