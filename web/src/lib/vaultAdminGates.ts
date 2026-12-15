// 保险箱的「全局配置类」入口权限收口。
// 服务端已把三个接口收紧为仅管理员(server/api.go 的 vaultAdminOnlyPaths):
//   POST /api/vault/setup    创建保险箱
//   POST /api/vault/password 修改保险箱密码
//   POST /api/vault/migrate  迁移旧容器(加密旧文件)
// 普通 user / viewer 调用会拿到 403,所以 Web 端必须在「不可见」与「不可执行」两层都收口:
// 模板里不渲染入口,handler 里也要早退,避免留下点了就报错的按钮。
//
// 注意:「移入保险箱」(/api/vault/import、/api/vault/upload)对所有登录角色开放,
// 不在此表内,导入链路不受影响。

/** 仅管理员可用的保险箱入口。 */
export type VaultAdminSurface = 'setup' | 'chpw' | 'migrate'

/** 服务端收紧为 admin-only 的三个入口。 */
export const VAULT_ADMIN_SURFACES: readonly VaultAdminSurface[] = ['setup', 'chpw', 'migrate']

/** 非管理员看到的替代文案(不可执行的入口用它替代按钮)。 */
export const VAULT_ADMIN_NOTICE = '请联系管理员在服务器上操作'

/**
 * 该入口对当前角色是否可用:既是「能不能看见」,也是「能不能执行」。
 * 非管理员一律 false —— 隐藏入口的同时,handler 也要早退。
 */
export function vaultAdminSurfaceAllowed(isAdmin: boolean, surface: VaultAdminSurface): boolean {
  return isAdmin && VAULT_ADMIN_SURFACES.includes(surface)
}
