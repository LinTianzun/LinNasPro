// 「全局单文件上限(MB)」的纯逻辑(便于单测)。
//
// 语义与服务端保持一致:
// - 0 = 不限制(老用户升级后默认就是这个值,避免突然被拦);
// - 负数按 0 处理(不限制);
// - 上限 100 TB(100 * 1024 * 1024 MB),与服务端 settings.go 的夹取一致。
//
// 服务端在两处校验该值:
// - server/upload.go handleUploadInit:按声明大小拦(400);
// - server/upload.go handleUploadComplete:按实际落盘大小复核(413)。

/** 单文件上限的最大值(MB)——与服务端 100*1024*1024 一致。 */
export const MAX_FILE_MB_LIMIT = 104857600

/** 新装默认 10 GB(与 defaultTrashMaxMB 同量级);与服务端 defaultMaxFileMB 一致。 */
export const DEFAULT_MAX_FILE_MB = 10240

/**
 * 归一化用户输入的上限值。
 * - 非数字 / NaN / 空 → 0(不限制);
 * - 负数 → 0;
 * - 超过上限 → 夹到上限;
 * - 数字字符串 → 转成数字。
 */
export function normalizeMaxFileMB(value: number | string | null | undefined): number {
  if (value === null || value === undefined || value === '') return 0
  const n = typeof value === 'number' ? value : Number(String(value).trim())
  if (!Number.isFinite(n)) return 0
  const int = Math.trunc(n)
  if (int <= 0) return 0
  if (int > MAX_FILE_MB_LIMIT) return MAX_FILE_MB_LIMIT
  return int
}

/**
 * 把服务端读到的值转成输入框里的值:
 * 老服务端 / 老配置没有该字段时按新装默认值(10 GB)展示,与服务端 defaultMaxFileMB 对齐。
 */
export function maxFileMBFromServer(value: number | null | undefined): number {
  if (value === null || value === undefined) return DEFAULT_MAX_FILE_MB
  return normalizeMaxFileMB(value)
}
