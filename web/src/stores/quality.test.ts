// quality store 单测(task-6):记忆档位 / 弱网建议 / 深链档位 / 暗角预览 / 并发加载。
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { PublicQualityProfile } from '@/api/modules/quality'
import { PROFILE_MEMORY_KEY, ORIGINAL_PROFILE_ID, useQualityStore } from './quality'

vi.mock('@/api/modules/quality', () => ({
  qualityAvailable: vi.fn(),
}))

import { qualityAvailable } from '@/api/modules/quality'

const mockAvailable = vi.mocked(qualityAvailable)

function profile(id: string, extra: Partial<PublicQualityProfile> = {}): PublicQualityProfile {
  return {
    id,
    label: id,
    clarity: { mode: 'direct' },
    superRes: { mode: 'off' },
    burnEnabled: false,
    note: '',
    available: true,
    ...extra,
  }
}

function defaultProfiles(): PublicQualityProfile[] {
  return [
    profile('original', { label: '原画' }),
    profile('mobile-data', { label: '省流量', available: true }),
    profile('480p', { label: '480P' }),
    profile('mobile-lite', { label: '极简' }),
  ]
}

// vitest 环境是 node,没有 localStorage;补一个可清空的内存版(含模拟异常的能力)。
let storage: Map<string, string>
let failStorage = false

function installStorage(): void {
  storage = new Map<string, string>()
  failStorage = false
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      getItem: (k: string) => {
        if (failStorage) throw new Error('SecurityError')
        return storage.get(k) ?? null
      },
      setItem: (k: string, v: string) => {
        if (failStorage) throw new Error('SecurityError')
        storage.set(k, String(v))
      },
      removeItem: (k: string) => storage.delete(k),
      clear: () => storage.clear(),
    },
  })
}

function deferred<T>() {
  let resolve!: (v: T) => void
  let reject!: (e: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

async function loadWith(profiles: PublicQualityProfile[], currentBefore?: string): Promise<void> {
  mockAvailable.mockResolvedValueOnce({ profiles, defaultProfile: ORIGINAL_PROFILE_ID })
  const s = useQualityStore()
  await s.load('pc')
  if (currentBefore) s.currentProfileId = currentBefore
}

describe('quality store 记忆档位', () => {
  beforeEach(() => {
    installStorage()
    setActivePinia(createPinia())
    mockAvailable.mockReset()
    vi.unstubAllGlobals()
  })
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('首次 load 时若仍是原画,采用本机记忆的可用档位;不采用服务端 defaultProfile', async () => {
    storage.set(PROFILE_MEMORY_KEY, '480p')
    mockAvailable.mockResolvedValueOnce({ profiles: defaultProfiles(), defaultProfile: 'mobile-data' })
    const s = useQualityStore()
    await s.load('pc')
    expect(s.loaded).toBe(true)
    expect(s.currentProfileId).toBe('480p')
  })

  it('记忆档位不存在 / 不可用时保持原画', async () => {
    storage.set(PROFILE_MEMORY_KEY, 'deleted-profile')
    mockAvailable.mockResolvedValueOnce({ profiles: defaultProfiles(), defaultProfile: ORIGINAL_PROFILE_ID })
    let s = useQualityStore()
    await s.load('pc')
    expect(s.currentProfileId).toBe(ORIGINAL_PROFILE_ID)

    // 不可用
    setActivePinia(createPinia())
    storage.set(PROFILE_MEMORY_KEY, '480p')
    mockAvailable.mockResolvedValueOnce({
      profiles: [profile('original'), profile('480p', { available: false })],
      defaultProfile: ORIGINAL_PROFILE_ID,
    })
    s = useQualityStore()
    await s.load('pc')
    expect(s.currentProfileId).toBe(ORIGINAL_PROFILE_ID)
  })

  it('用户已显式选中非原画档位时,再次 load 不覆盖当前档位', async () => {
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    expect(s.setProfile('480p')).toBe(true)
    expect(storage.get(PROFILE_MEMORY_KEY)).toBe('480p')
    // 模拟另一标签页改了记忆
    storage.set(PROFILE_MEMORY_KEY, 'mobile-lite')
    mockAvailable.mockResolvedValueOnce({ profiles: defaultProfiles(), defaultProfile: ORIGINAL_PROFILE_ID })
    await s.load('pc')
    expect(s.currentProfileId).toBe('480p')
  })

  it('当前档位失效时优先回退到仍可用的记忆档位,其次原画', async () => {
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    s.setProfile('mobile-lite')
    // 模拟记忆指向另一个仍可用的档位,而当前档位在新列表里消失
    storage.set(PROFILE_MEMORY_KEY, '480p')
    mockAvailable.mockResolvedValueOnce({
      profiles: [profile('original'), profile('480p'), profile('mobile-data')],
      defaultProfile: ORIGINAL_PROFILE_ID,
    })
    await s.load('pc')
    expect(s.currentProfileId).toBe('480p')

    // 当前档位失效且无可用记忆 → 原画
    setActivePinia(createPinia())
    storage.clear()
    await loadWith(defaultProfiles())
    const s2 = useQualityStore()
    s2.currentProfileId = 'ghost'
    mockAvailable.mockResolvedValueOnce({ profiles: defaultProfiles(), defaultProfile: ORIGINAL_PROFILE_ID })
    await s2.load('pc')
    expect(s2.currentProfileId).toBe(ORIGINAL_PROFILE_ID)
  })

  it('setProfile 成功后写 localStorage;非法/不可用档位返回 false 且不改状态与记忆', async () => {
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    s.currentProfileId = ORIGINAL_PROFILE_ID
    expect(s.setProfile('480p')).toBe(true)
    expect(s.currentProfileId).toBe('480p')
    expect(storage.get(PROFILE_MEMORY_KEY)).toBe('480p')

    expect(s.setProfile('nope')).toBe(false)
    expect(s.currentProfileId).toBe('480p')
    expect(storage.get(PROFILE_MEMORY_KEY)).toBe('480p')

    s.profiles = [profile('original'), profile('480p', { available: false })]
    expect(s.setProfile('480p')).toBe(false)
    expect(s.currentProfileId).toBe('480p')
  })

  it('resetForNewVideo 使用记忆档位(可用时),并清空预览参数', async () => {
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    s.setProfile('480p')
    s.setPreviewFilter('hue', 20)
    s.setPreviewFilter('vignette', 0.4)
    s.resetForNewVideo()
    expect(s.currentProfileId).toBe('480p')
    expect(s.hasPreview).toBe(false)
    expect(s.previewCss).toBe('')
    expect(s.previewVignette).toBe(0)

    // 记忆失效 → 原画
    storage.set(PROFILE_MEMORY_KEY, 'gone')
    s.resetForNewVideo()
    expect(s.currentProfileId).toBe(ORIGINAL_PROFILE_ID)
  })

  it('存储抛异常时记忆读写静默降级,不影响切档与复位', async () => {
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    failStorage = true
    expect(s.setProfile('480p')).toBe(true)
    expect(s.currentProfileId).toBe('480p')
    expect(() => s.resetForNewVideo()).not.toThrow()
    expect(s.currentProfileId).toBe(ORIGINAL_PROFILE_ID)
  })
})

describe('quality store 深链档位 applyDeepLinkProfile', () => {
  beforeEach(() => {
    installStorage()
    setActivePinia(createPinia())
    mockAvailable.mockReset()
  })

  it('未加载/空值/未知/不可用返回 false 且不改状态', async () => {
    const s = useQualityStore()
    expect(s.applyDeepLinkProfile('480p')).toBe(false)
    await loadWith(defaultProfiles())
    expect(s.applyDeepLinkProfile('')).toBe(false)
    expect(s.applyDeepLinkProfile('   ')).toBe(false)
    expect(s.applyDeepLinkProfile('nope')).toBe(false)
    s.profiles = [profile('original'), profile('480p', { available: false })]
    expect(s.applyDeepLinkProfile('480p')).toBe(false)
    expect(s.currentProfileId).toBe(ORIGINAL_PROFILE_ID)
  })

  it('可用档位切档成功、持久化,并忽略首尾空白', async () => {
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    expect(s.applyDeepLinkProfile(' 480p ')).toBe(true)
    expect(s.currentProfileId).toBe('480p')
    expect(storage.get(PROFILE_MEMORY_KEY)).toBe('480p')
    expect(s.applyDeepLinkProfile(ORIGINAL_PROFILE_ID)).toBe(true)
    expect(s.currentProfileId).toBe(ORIGINAL_PROFILE_ID)
    expect(storage.get(PROFILE_MEMORY_KEY)).toBe(ORIGINAL_PROFILE_ID)
  })
})

describe('quality store 弱网建议 lowProfileSuggestion', () => {
  beforeEach(() => {
    installStorage()
    setActivePinia(createPinia())
    mockAvailable.mockReset()
    vi.unstubAllGlobals()
  })
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('弱网 + 已加载 + 当前非低流量档 → 按优先级建议第一个可用低流量档;已在低流量档则不再建议', async () => {
    vi.stubGlobal('navigator', { connection: { effectiveType: '2g' } })
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    expect(s.lowProfileSuggestion?.id).toBe('mobile-data')

    // 已切到低流量档:契约要求不再建议
    s.setProfile('mobile-data')
    expect(s.lowProfileSuggestion).toBeNull()

    // 回到原画:跳过不可用的 mobile-data,建议下一个可用低流量档
    s.currentProfileId = ORIGINAL_PROFILE_ID
    s.profiles = [profile('original'), profile('mobile-data', { available: false }), profile('480p'), profile('mobile-lite')]
    expect(s.lowProfileSuggestion?.id).toBe('480p')

    s.profiles = [profile('original'), profile('480p', { available: false }), profile('mobile-lite')]
    expect(s.lowProfileSuggestion?.id).toBe('mobile-lite')
  })

  it('非弱网 / 未加载 / 已是低流量档 / 无候选时为 null', async () => {
    vi.stubGlobal('navigator', { connection: { effectiveType: '4g', downlink: 10 } })
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    expect(s.lowProfileSuggestion).toBeNull()

    // 弱网但未加载
    vi.stubGlobal('navigator', { connection: { saveData: true } })
    setActivePinia(createPinia())
    expect(useQualityStore().lowProfileSuggestion).toBeNull()

    // 弱网且已加载,但当前已是低流量档
    await loadWith(defaultProfiles())
    const s2 = useQualityStore()
    s2.currentProfileId = '480p'
    expect(s2.lowProfileSuggestion).toBeNull()

    // 弱网且已加载,但只有原画
    setActivePinia(createPinia())
    await loadWith([profile('original')])
    expect(useQualityStore().lowProfileSuggestion).toBeNull()

    // Node 环境无 navigator.connection
    vi.unstubAllGlobals()
    setActivePinia(createPinia())
    await loadWith(defaultProfiles())
    expect(useQualityStore().lowProfileSuggestion).toBeNull()
  })
})

// 档位展示名只来自服务端下发(轻量 QoL):store 不做任何本地译名映射,
// 服务端没给 label 时回退档位 id 本身,而不是拼一个中文兜底。
describe('quality store 档位展示名 currentLabel', () => {
  beforeEach(() => {
    installStorage()
    setActivePinia(createPinia())
    mockAvailable.mockReset()
  })

  it('未加载时回退当前档位 id(original),不回头拼「原画」', () => {
    const s = useQualityStore()
    expect(s.profiles).toHaveLength(0)
    expect(s.currentLabel).toBe(ORIGINAL_PROFILE_ID)
  })

  it('返回服务端下发的 label 原样;label 为空/缺失时回退 id', async () => {
    await loadWith([
      profile('original', { label: '原始画质' }),
      profile('enhance-1080p', { label: '1080P 增强' }),
      profile('mobile-lite', { label: '   ' }),
    ])
    const s = useQualityStore()
    expect(s.currentLabel).toBe('原始画质')

    s.currentProfileId = 'enhance-1080p'
    expect(s.currentLabel).toBe('1080P 增强')

    s.currentProfileId = 'mobile-lite'
    expect(s.currentLabel).toBe('mobile-lite')

    // 当前档位不在服务端列表里(被删除/未下发)同样只回退 id。
    s.currentProfileId = 'ghost-profile'
    expect(s.currentLabel).toBe('ghost-profile')
  })

  it('加载失败不影响 currentLabel 回退到 id', async () => {
    mockAvailable.mockRejectedValueOnce(new Error('offline'))
    const s = useQualityStore()
    await s.load('pc')
    expect(s.loaded).toBe(false)
    expect(s.currentLabel).toBe(ORIGINAL_PROFILE_ID)
  })
})

describe('quality store 区分清晰度档与纯滤镜档', () => {
  const filterPreset = (id: string, label: string): PublicQualityProfile =>
    profile(id, {
      label,
      kind: 'filter',
      clarity: { mode: 'transcode', videoBps: 8_000_000, container: 'frag-mp4' },
      filters: [{ kind: 'saturate', value: 1.3 }],
    })

  beforeEach(() => {
    installStorage()
    setActivePinia(createPinia())
    mockAvailable.mockReset()
  })

  it('清晰度菜单列表剔除 preset-* / filter-* 纯滤镜档', async () => {
    await loadWith([
      ...defaultProfiles(),
      filterPreset('preset-vivid', '鲜艳'),
      filterPreset('filter-abc123', '自定义滤镜'),
    ])
    const s = useQualityStore()
    expect(s.clarityProfiles.map((p) => p.id)).toEqual([
      'original',
      'mobile-data',
      '480p',
      'mobile-lite',
    ])
  })

  it('正在播纯滤镜档时清晰度展示回落原画,且不写入清晰度记忆', async () => {
    await loadWith([...defaultProfiles(), filterPreset('filter-abc123', '自定义滤镜')])
    const s = useQualityStore()
    expect(s.setProfile('filter-abc123')).toBe(true)
    expect(s.currentProfileId).toBe('filter-abc123')
    expect(s.currentClarityProfileId).toBe('original')
    expect(s.currentLabel).toBe('原画')
    expect(localStorage.getItem(PROFILE_MEMORY_KEY)).toBeNull()
  })

  it('旧记忆是纯滤镜档时加载忽略它并回落原画', async () => {
    localStorage.setItem(PROFILE_MEMORY_KEY, 'preset-vivid')
    await loadWith([...defaultProfiles(), filterPreset('preset-vivid', '鲜艳')])
    const s = useQualityStore()
    expect(s.currentProfileId).toBe('original')
  })
})

describe('quality store 预览参数与暗角', () => {
  beforeEach(() => {
    installStorage()
    setActivePinia(createPinia())
    mockAvailable.mockReset()
  })

  it('previewVignette 反映 previewFilters 并 clamp;previewCss 含 hue-rotate', () => {
    const s = useQualityStore()
    expect(s.previewVignette).toBe(0)
    s.setPreviewFilter('vignette', 0.4)
    expect(s.previewVignette).toBe(0.4)
    s.setPreviewFilter('vignette', 5)
    expect(s.previewVignette).toBe(1)
    s.setPreviewParams({ vignette: -1, hue: -30 })
    expect(s.previewVignette).toBe(0)
    expect(s.previewCss).toBe('hue-rotate(-30deg)')
    s.resetPreviewFilters()
    expect(s.previewVignette).toBe(0)
    expect(s.hasPreview).toBe(false)
  })
})

describe('quality store 加载并发与失败', () => {
  beforeEach(() => {
    installStorage()
    setActivePinia(createPinia())
    mockAvailable.mockReset()
  })

  it('同 client 并发 load 共享一个在途请求', async () => {
    const d = deferred<{ profiles: PublicQualityProfile[]; defaultProfile: string }>()
    mockAvailable.mockReturnValueOnce(d.promise)
    const s = useQualityStore()
    const p1 = s.load('pc')
    const p2 = s.load('pc')
    expect(mockAvailable).toHaveBeenCalledTimes(1)
    d.resolve({ profiles: defaultProfiles(), defaultProfile: ORIGINAL_PROFILE_ID })
    await Promise.all([p1, p2])
    expect(s.loaded).toBe(true)
    expect(mockAvailable).toHaveBeenCalledTimes(1)
  })

  it('不同 client 乱序返回时旧响应不覆盖新列表', async () => {
    const pc = deferred<{ profiles: PublicQualityProfile[]; defaultProfile: string }>()
    const android = deferred<{ profiles: PublicQualityProfile[]; defaultProfile: string }>()
    mockAvailable.mockReturnValueOnce(pc.promise).mockReturnValueOnce(android.promise)
    const s = useQualityStore()
    const p1 = s.load('pc')
    const p2 = s.load('android')
    android.resolve({ profiles: [profile('original'), profile('mobile-data')], defaultProfile: ORIGINAL_PROFILE_ID })
    await p2
    expect(s.profiles.map((p) => p.id)).toEqual(['original', 'mobile-data'])
    pc.resolve({ profiles: [profile('original'), profile('480p')], defaultProfile: ORIGINAL_PROFILE_ID })
    await p1
    expect(s.profiles.map((p) => p.id)).toEqual(['original', 'mobile-data'])
    expect(s.loaded).toBe(true)
    expect(s.loading).toBe(false)
  })

  it('force load 不重用滤镜创建前的在途请求,旧响应晚到也不覆盖新档位列表', async () => {
    const stale = deferred<{ profiles: PublicQualityProfile[]; defaultProfile: string }>()
    const fresh = deferred<{ profiles: PublicQualityProfile[]; defaultProfile: string }>()
    mockAvailable.mockReturnValueOnce(stale.promise).mockReturnValueOnce(fresh.promise)
    const s = useQualityStore()
    const p1 = s.load('pc')
    const p2 = s.load('pc', true)
    expect(mockAvailable).toHaveBeenCalledTimes(2)
    const filterProfile = profile('filter-abc123', {
      label: '鲜艳',
      kind: 'filter',
      clarity: { mode: 'transcode', videoBps: 8_000_000, container: 'frag-mp4' },
      filters: [{ kind: 'saturate', value: 1.3 }],
    })
    fresh.resolve({ profiles: [...defaultProfiles(), filterProfile], defaultProfile: ORIGINAL_PROFILE_ID })
    await p2
    expect(s.profiles.map((p) => p.id)).toContain('filter-abc123')
    expect(s.loading).toBe(false)
    // 旧请求（不含新滤镜档）晚到:按 loadSeq 丢弃
    stale.resolve({ profiles: defaultProfiles(), defaultProfile: ORIGINAL_PROFILE_ID })
    await p1
    expect(s.profiles.map((p) => p.id)).toContain('filter-abc123')
    expect(s.setProfile('filter-abc123')).toBe(true)
    expect(s.currentProfileId).toBe('filter-abc123')
    expect(s.currentClarityProfileId).toBe('original')
  })

  it('upsertProfile 在 /available 刷新失败时补齐新滤镜档,支持随后切回清晰度档', async () => {
    await loadWith(defaultProfiles())
    const s = useQualityStore()
    s.upsertProfile(
      profile('filter-new', {
        label: '胶片',
        kind: 'filter',
        clarity: { mode: 'transcode', videoBps: 8_000_000, container: 'frag-mp4' },
        filters: [{ kind: 'sepia', value: 0.25 }],
      }),
    )
    expect(s.setProfile('filter-new')).toBe(true)
    expect(s.currentProfileId).toBe('filter-new')
    expect(s.clarityProfiles.some((p) => p.id === 'filter-new')).toBe(false)
    // 随后切清晰度 480p,currentProfileId 正确更新
    expect(s.setProfile('480p')).toBe(true)
    expect(s.currentProfileId).toBe('480p')
    expect(s.currentClarityProfileId).toBe('480p')
    // 重复 upsert 同 id 是替换而不是新增
    s.upsertProfile(profile('filter-new', { label: '胶片2', kind: 'filter' }))
    expect(s.profiles.filter((p) => p.id === 'filter-new')).toHaveLength(1)
    expect(s.profiles.find((p) => p.id === 'filter-new')?.label).toBe('胶片2')
  })

  it('加载失败记录 error、不置 loaded,下次可重试', async () => {
    mockAvailable.mockRejectedValueOnce(new Error('boom'))
    const s = useQualityStore()
    await s.load('pc')
    expect(s.loaded).toBe(false)
    expect(s.error).toBe('boom')
    expect(s.currentProfileId).toBe(ORIGINAL_PROFILE_ID)

    mockAvailable.mockResolvedValueOnce({ profiles: defaultProfiles(), defaultProfile: ORIGINAL_PROFILE_ID })
    await s.load('pc')
    expect(s.loaded).toBe(true)
    expect(s.error).toBe('')
  })
})
