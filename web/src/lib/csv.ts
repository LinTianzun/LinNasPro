// CSV 导出:纯函数生成文本 + 浏览器下载(带 BOM,便于 Excel 正确识别中文)。

type CsvCell = string | number | boolean | null | undefined

/** 把表头与行数据转成 CSV 文本(RFC 4180 转义,CRLF 换行)。 */
export function toCsv(headers: string[], rows: CsvCell[][]): string {
  const esc = (v: CsvCell): string => {
    const s = v == null ? '' : String(v)
    return /[",\r\n]/.test(s) ? `"${s.replace(/"/g, '""')}"` : s
  }
  return [headers, ...rows].map((r) => r.map(esc).join(',')).join('\r\n')
}

/** 触发浏览器下载 CSV 文件。非浏览器环境(单测)直接跳过。 */
export function downloadCsv(filename: string, csv: string): void {
  if (typeof document === 'undefined') return
  const blob = new Blob(['\ufeff' + csv], { type: 'text/csv;charset=utf-8' })
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  URL.revokeObjectURL(url)
}
