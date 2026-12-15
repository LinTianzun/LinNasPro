import { describe, expect, it } from 'vitest'
import {
  VAULT_ADMIN_NOTICE,
  VAULT_ADMIN_SURFACES,
  vaultAdminSurfaceAllowed,
} from './vaultAdminGates'

describe('vaultAdminSurfaceAllowed', () => {
  it('管理员可用三个 admin-only 入口', () => {
    expect(vaultAdminSurfaceAllowed(true, 'setup')).toBe(true)
    expect(vaultAdminSurfaceAllowed(true, 'chpw')).toBe(true)
    expect(vaultAdminSurfaceAllowed(true, 'migrate')).toBe(true)
  })

  it('普通 user / viewer 三个入口都不可用(既不可见也不可执行)', () => {
    for (const surface of VAULT_ADMIN_SURFACES) {
      expect(vaultAdminSurfaceAllowed(false, surface)).toBe(false)
    }
  })

  it('入口表只含服务端收紧的三个接口', () => {
    expect(VAULT_ADMIN_SURFACES).toEqual(['setup', 'chpw', 'migrate'])
  })

  it('提示文案指向管理员在服务器上操作', () => {
    expect(VAULT_ADMIN_NOTICE).toContain('管理员')
    expect(VAULT_ADMIN_NOTICE).toContain('服务器')
  })
})
