// 保险箱路径与面包屑虚拟路径(/v/...)之间的转换。
// 保险箱接口使用「相对保险箱根」的路径(根为空串),面包屑组件使用 /v/... 形式。

/** 相对路径 → 面包屑虚拟路径。根目录为空串时返回 /v。 */
export function vaultCrumbPath(rel: string): string {
  const clean = (rel ?? '').replace(/^\/+/, '').replace(/\/+$/, '')
  return clean ? `/v/${clean}` : '/v'
}

/** 面包屑虚拟路径 → 相对保险箱根的路径。/v 本身映射为空串。 */
export function vaultRelFromCrumb(vp: string): string {
  return (vp ?? '')
    .replace(/^\/v(?=\/|$)/, '')
    .replace(/^\/+/, '')
    .replace(/\/+$/, '')
}
