/**
 * 保险箱平铺清单的错误文案归一(N-19b)。
 *
 * VaultView 的错误态分两层:
 * - 内联提示(scopeError && scopeHasContent):列表保留,错误只占一行;
 * - 整块错误态(scopeError && !scopeHasContent → LnErrorState):一条数据都没读到。
 *
 * 这里的纯函数负责把「兜底扫描结果 + 接口报错」归一成这两种文案之一,
 * 三条铁律:
 * 1. 读到了内容(listLen > 0)永远不算整块失败,最多给内联提示;
 * 2. 一条都没读到才允许出现「读取保险箱失败」这类整块文案;
 * 3. 完全没有失败(failed === 0 且没有接口报错)返回空串,不误报。
 */
export function flatFallbackMessage(failed: number, listLen: number, apiMsg = ''): string {
  if (listLen > 0) {
    const tail = failed > 0 ? `（${failed} 个目录读取失败）` : ''
    // apiMsg 有值说明是「接口本身挂了,靠本地兜底读出部分文件」的场景。
    if (apiMsg) return `服务端清单接口失败,兜底读出 ${listLen} 个文件${tail}`
    return failed > 0 ? `有 ${failed} 个目录读取失败,清单可能不完整` : ''
  }
  if (apiMsg) return `读取保险箱失败：${apiMsg}`
  if (failed > 0) return `读取保险箱失败：${failed} 个目录都读不到`
  return ''
}
