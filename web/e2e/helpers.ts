// E2E 共用小工具：登录、跳转、可访问性断言。
import { expect, type Page } from '@playwright/test'
import AxeBuilder from '@axe-core/playwright'

/** 用 mock 的 admin/admin 登录，成功后停在 /overview。 */
export async function login(page: Page): Promise<void> {
  await page.goto('/')
  await page.getByPlaceholder('输入用户名').fill('admin')
  await page.getByPlaceholder('输入密码').fill('admin')
  await page.getByRole('button', { name: '登 录' }).click()
  await expect(page).toHaveURL(/#\/overview/)
}

/**
 * 可访问性守卫：只拦 serious / critical，避免历史遗留的 minor 噪声挡住 CI。
 * 返回的 violations 已在断言信息里可读。
 */
export async function expectNoSeriousA11y(page: Page): Promise<void> {
  const result = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze()
  const serious = result.violations.filter((v) => v.impact === 'serious' || v.impact === 'critical')
  const summary = serious
    .map((v) => `${v.id}(${v.impact}): ${v.help} → ${v.nodes.slice(0, 3).map((n) => n.target.join(' ')).join(' | ')}`)
    .join('\n')
  expect(serious, `可访问性问题:\n${summary}`).toEqual([])
}
