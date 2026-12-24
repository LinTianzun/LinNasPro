// E2E:用户反馈 —— 顶栏入口 / 提交到 GitHub Issues(后端代理,mock) / 管理员通道配置。
// 全部 API 被 mock,不依赖 Go 后端,不触碰真实 GitHub。
import { test, expect, type Page } from './fixtures'
import { login } from './helpers'

interface FeedbackMockState {
  configured: boolean
  repo: string
  tokenSet: boolean
  source: '' | 'env' | 'config'
  patches: Record<string, unknown>[]
  submits: Record<string, unknown>[]
  history: Record<string, unknown>[]
}

async function mockFeedback(page: Page, opts: { configured?: boolean } = {}): Promise<FeedbackMockState> {
  const state: FeedbackMockState = {
    configured: opts.configured ?? true,
    repo: opts.configured === false ? '' : 'LinTianzun/LinNasPro',
    tokenSet: opts.configured ?? true,
    source: opts.configured === false ? '' : 'config',
    patches: [],
    submits: [],
    history: [],
  }
  const settingsPayload = () => ({
    feedbackRepo: state.repo,
    feedbackTokenSet: state.tokenSet,
    feedbackTokenSource: state.source,
    feedbackConfigured: state.configured,
  })
  await page.route('**/api/feedback/status', async (route) => {
    await route.fulfill({
      json: {
        configured: state.configured,
        repo: state.repo,
        repoUrl: state.repo ? `https://github.com/${state.repo}` : '',
        issuesUrl: state.repo ? `https://github.com/${state.repo}/issues` : '',
        tokenSource: state.source,
      },
    })
  })
  await page.route('**/api/feedback/history', async (route) => {
    await route.fulfill({ json: { items: state.history } })
  })
  await page.route('**/api/feedback', async (route) => {
    if (route.request().method() !== 'POST') {
      await route.fulfill({ status: 405, json: { error: 'method not allowed' } })
      return
    }
    const body = route.request().postDataJSON() as Record<string, unknown>
    state.submits.push(body)
    state.history.unshift({
      id: 'h-42',
      number: 42,
      url: `https://github.com/${state.repo}/issues/42`,
      repo: state.repo,
      category: body.category,
      categoryLabel: '功能建议',
      title: body.title,
      platform: body.platform,
      clientVersion: body.clientVersion,
      createdAt: Date.UTC(2026, 11, 24, 10, 0, 0),
    })
    await route.fulfill({
      status: 201,
      json: { ok: true, number: 42, url: `https://github.com/${state.repo}/issues/42`, repo: state.repo },
    })
  })
  await page.route('**/api/settings', async (route) => {
    if (route.request().method() === 'POST') {
      const patch = route.request().postDataJSON() as Record<string, unknown>
      state.patches.push(patch)
      if (typeof patch.feedbackRepo === 'string') state.repo = patch.feedbackRepo
      if (patch.clearFeedbackToken) state.tokenSet = false
      else if (typeof patch.feedbackToken === 'string' && patch.feedbackToken) state.tokenSet = true
      state.source = state.tokenSet ? 'config' : ''
      state.configured = !!(state.repo && state.tokenSet)
      await route.fulfill({ json: { ok: true, ...settingsPayload() } })
      return
    }
    await route.fulfill({ json: settingsPayload() })
  })
  return state
}

test.describe('用户反馈', () => {
  test('顶栏入口 → 提交反馈 → 显示 GitHub Issue 链接', async ({ page, setupMock }) => {
    let state: FeedbackMockState | null = null
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [async (p) => { state = await mockFeedback(p) }],
    })
    await login(page)

    await page.getByTestId('topbar-feedback').click()
    await expect(page.getByRole('dialog')).toBeVisible()
    await expect(page.getByRole('dialog').getByText('反馈与建议')).toBeVisible()
    await expect(page.getByRole('dialog').getByText('提交后会创建公开的 GitHub Issue')).toBeVisible()

    // 通道已就绪时按钮始终可点:未填够字数也能点,并给出明确的校验提示。
    const submitBtn = page.getByRole('dialog').getByRole('button', { name: '提交反馈' })
    await expect(submitBtn).toBeEnabled()
    await submitBtn.click()
    await expect(page.getByRole('dialog').getByText('标题需为 2–100 个字')).toBeVisible()

    await page.getByRole('button', { name: '功能建议' }).click()
    await page.getByPlaceholder('例如：播放器全屏时控制条会遮挡字幕').fill('希望书架支持自定义分组')
    await page.getByPlaceholder('发生了什么？在哪个页面？你期望它怎样工作？').fill('书架书变多之后不好找，希望可以自己建分组并拖动排序。')
    await page.getByPlaceholder('例如：@your-github 或邮箱').fill('@tester')
    await page.getByRole('button', { name: '提交反馈' }).click()

    await expect(page.getByRole('dialog').getByText('反馈已提交，感谢你帮 LinNasPro 变得更好')).toBeVisible()
    const link = page.getByRole('link', { name: /在 GitHub 查看 Issue #42/ })
    await expect(link).toBeVisible()
    await expect(link).toHaveAttribute('href', 'https://github.com/LinTianzun/LinNasPro/issues/42')
    // 提交后「我的反馈」刷新并展示刚提交的条目。
    const hist = page.getByRole('dialog').getByTestId('feedback-history')
    await expect(hist).toBeVisible()
    await expect(hist).toContainText('希望书架支持自定义分组')
    await expect(hist).toContainText('#42')

    const sub = state!.submits[0]
    expect(sub.category).toBe('feature')
    expect(sub.platform).toBe('web')
    expect(sub.title).toBe('希望书架支持自定义分组')
    expect(String(sub.content)).toContain('自己建分组')
    expect(sub.contact).toBe('@tester')
    expect(String(sub.diagnostics)).toContain('Web 管理端')

    // 关闭后再次打开应回到空白表单(组件按需挂载)。
    await page.getByRole('button', { name: '关闭' }).click()
    await expect(page.getByRole('dialog')).toHaveCount(0)
    await page.getByTestId('topbar-feedback').click()
    await expect(page.getByPlaceholder('例如：播放器全屏时控制条会遮挡字幕')).toHaveValue('')
  })

  test('通道未配置时禁用提交并提示管理员配置', async ({ page, setupMock }) => {
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [async (p) => { await mockFeedback(p, { configured: false }) }],
    })
    await login(page)

    await page.getByTestId('topbar-avatar').click()
    await page.getByTestId('topbar-feedback-menu').click()
    await expect(page.getByRole('dialog')).toBeVisible()
    await expect(page.getByRole('dialog').getByText('反馈通道尚未配置，暂时无法提交')).toBeVisible()
    await expect(page.getByRole('button', { name: '提交反馈' })).toBeDisabled()
  })

  test('系统设置 → 反馈与建议:管理员只读查看仓库,不再出现 Token / 清除 / 保存配置', async ({ page, setupMock }) => {
    await setupMock(page, {
      scenario: 'normal-user',
      extraRoutes: [async (p) => { await mockFeedback(p, { configured: true }) }],
    })
    await login(page)
    await page.goto('/#/settings?section=feedback')

    await expect(page.getByRole('heading', { name: /反馈与建议/ })).toBeVisible()
    await expect(page.getByText('反馈通道已就绪')).toBeVisible()
    // 只展示仓库且只读。
    const repoInput = page.getByPlaceholder('暂未配置')
    await expect(repoInput).toHaveValue('LinTianzun/LinNasPro')
    await expect(repoInput).toBeDisabled()
    // Token 输入框、清除按钮、保存配置按钮均已移除。
    await expect(page.locator('input[type="password"]')).toHaveCount(0)
    await expect(page.getByRole('button', { name: /清除已保存的 Token/ })).toHaveCount(0)
    await expect(page.getByRole('button', { name: '保存配置' })).toHaveCount(0)
    await expect(page.locator('body')).not.toContainText('GitHub Token')
    // 管理员下方可直接提交反馈。
    await expect(page.getByText('提交后会创建公开的 GitHub Issue')).toBeVisible()
  })
})