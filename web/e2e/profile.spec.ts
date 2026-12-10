// E2E:个人中心(头像从存储库选择 + 裁剪 + 上传)与用户管理停用提交。
import { test, expect } from './fixtures'
import { setupMock } from './mock/server'
import { login } from './helpers'

const json = (route: any, body: unknown) =>
  route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify(body) })

// 1×1 PNG:足够让 <img>/<canvas> 解码成功,不依赖真实图片资源。
const PNG = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8DwHwAFAAH/q842iQAAAABJRU5ErkJggg==', 'base64')

type ProfileState = {
  displayName: string
  hasAvatar: boolean
  avatarVersion: number
}

async function mockProfile(page: any, state: ProfileState) {
  await page.route('**/api/auth/profile*', async (route: any) => {
    const url = new URL(route.request().url())
    if (url.pathname === '/api/auth/profile' && route.request().method() === 'POST') {
      const body = JSON.parse(route.request().postData() ?? "{}") as { displayName?: string }
      state.displayName = (body.displayName ?? '').trim()
      return json(route, { ok: true, displayName: state.displayName })
    }
    return json(route, {
      id: 'u1', username: 'admin', displayName: state.displayName, role: 'admin',
      avatarUrl: state.hasAvatar ? `/api/auth/avatar?id=u1&v=${state.avatarVersion}` : '',
      avatarVersion: state.avatarVersion, hasAvatar: state.hasAvatar, mustChangePassword: false,
    })
  })
  await page.route('**/api/auth/avatar*', async (route: any) => {
    const method = route.request().method()
    if (method === 'POST') {
      state.hasAvatar = true
      state.avatarVersion++
    } else if (method === 'DELETE') {
      state.hasAvatar = false
      state.avatarVersion++
    }
    return json(route, { ok: true, avatarUrl: state.hasAvatar ? `/api/auth/avatar?id=u1&v=${state.avatarVersion}` : '', avatarVersion: state.avatarVersion })
  })
  await page.route('**/api/files/by-kind*', async (route: any) => {
    return json(route, {
      items: [{ libId: 'lib1', libName: '家庭影音', vpath: '/lib1/头像原图.png', name: '头像原图.png', size: 1024, modTime: 1, kind: 'image', dir: '/lib1' }],
      total: 1, limit: 60, offset: 0, kind: 'image',
    })
  })
  for (const path of ['**/api/thumb*', '**/api/raw*']) {
    await page.route(path, async (route: any) => route.fulfill({ status: 200, contentType: 'image/png', body: PNG }))
  }
}

test('个人中心:显示资料,改显示名后顶栏同步', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  const state: ProfileState = { displayName: '', hasAvatar: false, avatarVersion: 0 }
  await mockProfile(page, state)
  await login(page)
  await page.goto('/#/profile')

  await expect(page.getByTestId('profile-display-name')).toHaveText('admin')
  await expect(page.getByTestId('profile-username')).toHaveText('@admin')
  await page.getByTestId('profile-edit-name').click()
  await page.getByTestId('profile-name-input').fill('  阿明  ')
  await page.getByTestId('profile-save-name').click()
  await expect(page.getByTestId('profile-display-name')).toHaveText('阿明')
  await expect(page.getByTestId('topbar-avatar')).toContainText('阿')
})

test('个人中心:从存储库选图、裁剪上传、恢复默认', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  const state: ProfileState = { displayName: '', hasAvatar: false, avatarVersion: 0 }
  await mockProfile(page, state)
  await login(page)
  await page.goto('/#/profile')

  await expect(page.getByTestId('profile-avatar')).toContainText('A')
  await page.getByTestId('profile-change-avatar').click()
  await expect(page.getByTestId('avatar-pick-grid')).toBeVisible()
  await page.locator('[data-testid^="avatar-pick-/"]').first().click()
  await expect(page.getByTestId('avatar-crop-preview')).toBeVisible()
  await page.getByTestId('avatar-crop-zoom').fill('2')
  await page.getByTestId('avatar-crop-confirm').click()

  await expect(page.getByTestId('profile-avatar')).toBeVisible()
  await expect(page.getByTestId('profile-avatar')).toHaveJSProperty('tagName', 'IMG')
  await expect(page.getByTestId('profile-avatar')).toHaveAttribute('src', /v=1/)

  await page.getByTestId('profile-reset-avatar').click()
  await page.getByRole('button', { name: '确定' }).click()
  await expect(page.getByTestId('profile-avatar')).toHaveJSProperty('tagName', 'SPAN')
})

test('用户管理:停用按钮把 disabled 提交到后端', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await page.route('**/api/auth/profile*', async (route: any) => json(route, {
    id: 'u1', username: 'admin', displayName: '', role: 'admin',
    avatarUrl: '', avatarVersion: 0, hasAvatar: false, mustChangePassword: false,
  }))
  const users = [
    { id: 'u2', username: 'alice', role: 'user', createdAt: 1, disabled: false, displayName: '小林', avatarVersion: 0, avatarUrl: '' },
    { id: 'u3', username: 'bob', role: 'viewer', createdAt: 1, disabled: false },
  ]
  await page.route('**/api/users*', async (route: any) => {
    if (route.request().method() === 'GET') return json(route, users)
    return json(route, { ok: true })
  })
  const updates: Array<Record<string, unknown>> = []
  await page.route('**/api/users/update', async (route: any) => {
    updates.push(JSON.parse(route.request().postData() ?? "{}") as Record<string, unknown>)
    return json(route, { ok: true })
  })
  await login(page)
  await page.goto('/#/settings?section=users')

  await expect(page.getByText('小林', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '停用' }).first().click()
  expect(updates.length).toBe(1)
  expect(updates[0].id).toBe('u2')
  expect(updates[0].disabled).toBe(true)
})

test('个人中心:本地图片上传走裁剪链路', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  const state: ProfileState = { displayName: '', hasAvatar: false, avatarVersion: 0 }
  await mockProfile(page, state)
  await login(page)
  await page.goto('/#/profile')

  await page.getByTestId('profile-change-avatar').click()
  await expect(page.getByTestId('avatar-local-pick')).toBeVisible()
  await page.getByTestId('avatar-local-input').setInputFiles({
    name: 'me.png', mimeType: 'image/png', buffer: PNG,
  })
  await expect(page.getByTestId('avatar-crop-preview')).toBeVisible()
  await page.getByTestId('avatar-crop-confirm').click()
  await expect(page.getByTestId('profile-avatar')).toHaveJSProperty('tagName', 'IMG')
  await expect(page.getByTestId('profile-avatar')).toHaveAttribute('src', /v=1/)
})

test('顶栏头像菜单:个人中心与其他项左对齐', async ({ page, setupMock }) => {
  await setupMock(page, { scenario: 'normal-user' })
  await page.route('**/api/auth/profile*', async (route: any) => json(route, {
    id: 'u1', username: 'admin', displayName: '', role: 'admin',
    avatarUrl: '', avatarVersion: 0, hasAvatar: false, mustChangePassword: false,
  }))
  await login(page)
  await page.goto('/#/browse')
  await page.getByTestId('topbar-avatar').click()
  const profile = page.getByTestId('topbar-profile')
  const password = page.getByRole('button', { name: '修改密码' })
  await expect(profile).toBeVisible()
  const px = await profile.boundingBox()
  const bx = await password.boundingBox()
  expect(px).not.toBeNull()
  expect(bx).not.toBeNull()
  // 两项的文字起点应当一致(图标 + 10px gap 后),误差不超过 2px。
  expect(Math.abs(px!.x - bx!.x)).toBeLessThanOrEqual(2)
})
