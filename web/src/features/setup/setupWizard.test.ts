// 「稍后再说」单测(N-06):失败不能被吞掉。
// 失败时不能跳概览页(否则路由守卫会再把用户弹回向导,且用户不知情),
// 必须留在向导页并给出可读提示;成功才跳转。
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { setupSkipErrorMessage, skipSetup } from './setupSkip'

// vi.mock 的工厂会被提升到文件顶部,共享的桩必须用 vi.hoisted 提前建好。
const stubs = vi.hoisted(() => ({
  replace: vi.fn(),
  toast: vi.fn(),
  completeSetup: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ replace: stubs.replace }),
}))
vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({ completeSetup: stubs.completeSetup }),
}))
vi.mock('@/stores/toast', () => ({
  toast: (text: string, kind?: string) => stubs.toast(text, kind),
}))

import { useSetupSkip } from './useSetupSkip'

/** 构造一个带 status 的伪 ApiError(不 import client,避免拉入浏览器依赖)。 */
function apiError(status: number, message: string): Error & { status: number } {
  const e = new Error(message) as Error & { status: number }
  e.status = status
  return e
}

describe('setupSkip 错误文案', () => {
  it('服务端返回的普通失败:带上可读原因', () => {
    const msg = setupSkipErrorMessage(apiError(500, '服务端处理失败,请稍后重试'))
    expect(msg).toContain('服务端处理失败,请稍后重试')
    expect(msg).not.toContain('无法连接服务端')
  })

  it('网络 / 服务异常(status ≤ 0 或无 status):与普通失败区分开', () => {
    const noStatus = setupSkipErrorMessage(new TypeError('Failed to fetch'))
    expect(noStatus).toContain('无法连接服务端')

    const zeroStatus = setupSkipErrorMessage(apiError(0, '请求超时,请检查服务端是否响应'))
    expect(zeroStatus).toContain('无法连接服务端')
    expect(zeroStatus).toContain('请求超时,请检查服务端是否响应')
  })

  it('没有可读原因时用兜底文案', () => {
    expect(setupSkipErrorMessage(apiError(500, ''))).toBe('跳过向导失败,请稍后重试')
    expect(setupSkipErrorMessage(new Error('   '))).toContain('无法连接服务端')
  })
})

describe('skipSetup 行为', () => {
  it('失败:回调错误提示,不回调成功', async () => {
    const onSuccess = vi.fn()
    const onError = vi.fn()
    const ok = await skipSetup({
      completeSetup: async () => {
        throw apiError(500, '服务端处理失败,请稍后重试')
      },
      onSuccess,
      onError,
    })
    expect(ok).toBe(false)
    expect(onSuccess).not.toHaveBeenCalled()
    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0]).toContain('服务端处理失败,请稍后重试')
  })

  it('成功:回调成功,不回调错误', async () => {
    const onSuccess = vi.fn()
    const onError = vi.fn()
    const ok = await skipSetup({
      completeSetup: async () => ({ ok: true }),
      onSuccess,
      onError,
    })
    expect(ok).toBe(true)
    expect(onSuccess).toHaveBeenCalledTimes(1)
    expect(onError).not.toHaveBeenCalled()
  })
})

describe('useSetupSkip 接线', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('completeSetup 失败:不跳概览页,留在向导页并提示', async () => {
    stubs.completeSetup.mockRejectedValueOnce(apiError(500, '服务端处理失败,请稍后重试'))
    const { skip, skipErr } = useSetupSkip()

    await skip()

    expect(stubs.replace).not.toHaveBeenCalled()
    expect(stubs.toast).toHaveBeenCalledTimes(1)
    expect(stubs.toast.mock.calls[0][0]).toContain('服务端处理失败,请稍后重试')
    expect(stubs.toast.mock.calls[0][1]).toBe('err')
    expect(skipErr.value).toContain('服务端处理失败,请稍后重试')
  })

  it('completeSetup 网络异常:提示区分于普通失败', async () => {
    stubs.completeSetup.mockRejectedValueOnce(new TypeError('Failed to fetch'))
    const { skip, skipErr } = useSetupSkip()

    await skip()

    expect(stubs.replace).not.toHaveBeenCalled()
    expect(skipErr.value).toContain('无法连接服务端')
  })

  it('completeSetup 成功:跳概览页', async () => {
    stubs.completeSetup.mockResolvedValueOnce({ ok: true })
    const { skip, skipErr } = useSetupSkip()

    await skip()

    expect(stubs.replace).toHaveBeenCalledTimes(1)
    expect(stubs.replace).toHaveBeenCalledWith('/overview')
    expect(stubs.toast).not.toHaveBeenCalled()
    expect(skipErr.value).toBe('')
  })

  it('请求进行中:按钮禁用(loading),重复点击只发一次请求', async () => {
    const gate: { release?: () => void } = {}
    const pending = new Promise<unknown>((resolve) => {
      gate.release = () => resolve({ ok: true })
    })
    stubs.completeSetup.mockImplementationOnce(() => pending)
    const { skip, skipping } = useSetupSkip()

    const first = skip()
    expect(skipping.value).toBe(true)
    await skip() // 在飞,应被忽略
    expect(stubs.completeSetup).toHaveBeenCalledTimes(1)

    gate.release?.()
    await first
    expect(skipping.value).toBe(false)
    expect(stubs.replace).toHaveBeenCalledWith('/overview')
  })

  it('失败后重试:再次成功即可跳转', async () => {
    stubs.completeSetup.mockRejectedValueOnce(apiError(500, '服务端处理失败,请稍后重试'))
    stubs.completeSetup.mockResolvedValueOnce({ ok: true })
    const { skip, skipErr } = useSetupSkip()

    await skip()
    expect(stubs.replace).not.toHaveBeenCalled()
    expect(skipErr.value).not.toBe('')

    await skip()
    expect(stubs.replace).toHaveBeenCalledWith('/overview')
    // 重试时清掉上一次的错误
    expect(skipErr.value).toBe('')
  })
})
