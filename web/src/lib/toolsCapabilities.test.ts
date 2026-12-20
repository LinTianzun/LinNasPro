import { describe, expect, it } from 'vitest'
import {
  BLOCKING_CAPABILITIES,
  CAPABILITY_META,
  CAPABILITY_VALUES,
  blockingHint,
  blockingOf,
  capabilityBadges,
  capabilityMeta,
  clientScopeLabel,
  hasBlockingCapability,
  isCapability,
  isUsableOnClient,
  missingRequiredCapabilities,
  notApplicableView,
  prerequisiteLabel,
  prerequisiteLabels,
  riskMeta,
  toolNotApplicable,
} from './toolsCapabilities'
import type { ClientScope } from '@/api/modules/tools'

describe('能力标签目录(§4.1 十枚举)', () => {
  it('10 个标签、4 个拦截、元数据齐全', () => {
    expect(CAPABILITY_VALUES).toHaveLength(10)
    expect(BLOCKING_CAPABILITIES).toEqual(['offline-file-process', 'new-runtime-dep', 'needs-elevation', 'writes-registry'])
    for (const v of CAPABILITY_VALUES) {
      const m = CAPABILITY_META[v]
      expect(m.value).toBe(v)
      expect(m.label.length).toBeGreaterThan(0)
      expect(m.hint.length).toBeGreaterThan(0)
      expect(['neutral', 'ok', 'warn', 'urgent', 'info']).toContain(m.tone)
    }
  })

  it('isCapability 只认闭合枚举', () => {
    expect(isCapability('screen-capture')).toBe(true)
    expect(isCapability('gpu-accelerated')).toBe(false)
    expect(isCapability(undefined)).toBe(false)
  })
})

describe('徽章渲染', () => {
  it('按固定表顺序输出,与入参顺序无关', () => {
    const badges = capabilityBadges(['needs-client-app', 'network-stream'])
    expect(badges.map((b) => b.value)).toEqual(['network-stream', 'needs-client-app'])
  })

  it('未知标签降级展示而不是吞掉', () => {
    const badges = capabilityBadges(['screen-capture', 'future-tag'])
    expect(badges.map((b) => b.value)).toEqual(['screen-capture', 'future-tag'])
    expect(badges[1].label).toContain('future-tag')
    expect(badges[1].blocking).toBe(false)
  })

  it('去重、空值安全', () => {
    expect(capabilityBadges(['read-only', 'read-only'])).toHaveLength(1)
    expect(capabilityBadges(null)).toEqual([])
    expect(capabilityBadges(undefined)).toEqual([])
    expect(capabilityMeta('').label).toContain('未知')
  })

  it('拦截标签给出警示色 + 提示文案', () => {
    const blocked = blockingOf(['network-stream', 'needs-elevation'])
    expect(blocked.map((b) => b.value)).toEqual(['needs-elevation'])
    expect(blocked[0].tone).toBe('urgent')
    expect(hasBlockingCapability(['new-runtime-dep'])).toBe(true)
    expect(hasBlockingCapability(['read-only'])).toBe(false)
    expect(blockingHint(['needs-elevation', 'writes-registry'])).toContain('需系统提权')
    expect(blockingHint(['read-only'])).toBe('')
  })

  it('标签 × 类型必含项(§4.4)', () => {
    expect(missingRequiredCapabilities('A', ['read-only'])).toEqual(['screen-capture'])
    expect(missingRequiredCapabilities('A', ['screen-capture'])).toEqual([])
    expect(missingRequiredCapabilities('B', [])).toEqual(['network-stream'])
    expect(missingRequiredCapabilities('C', [])).toEqual([])
  })
})

describe('风险等级', () => {
  it('low / medium / high 有固定色阶', () => {
    expect(riskMeta('low').tone).toBe('ok')
    expect(riskMeta('medium').tone).toBe('warn')
    expect(riskMeta('high').tone).toBe('urgent')
  })

  it('未知等级不冒充 low', () => {
    const m = riskMeta('critical')
    expect(m.tone).toBe('neutral')
    expect(m.label).toContain('critical')
    expect(riskMeta(undefined).label).toBe('风险未知')
  })
})

describe('前置条件文案', () => {
  it('needs-client-app:xxx → 「需已安装 xxx」', () => {
    expect(prerequisiteLabel('needs-client-app:PotPlayer')).toBe('需已安装 PotPlayer')
    expect(prerequisiteLabel('needs-client-app:')).toBe('需已安装 播放器')
    expect(prerequisiteLabel('paid-license')).toBe('需自备付费授权')
    expect(prerequisiteLabel('unknown-code')).toBe('unknown-code')
    expect(prerequisiteLabel('')).toBe('')
  })

  it('整表过滤空值', () => {
    expect(prerequisiteLabels(['paid-license', '', 'needs-client-app:mpv'])).toEqual(['需自备付费授权', '需已安装 mpv'])
    expect(prerequisiteLabels(undefined)).toEqual([])
  })
})

describe('notApplicableReason 渲染分支(§4.3)', () => {
  it('无文案 → 什么都不渲染(不硬编码兜底文案)', () => {
    const v = notApplicableView({ client: 'pc', clients: ['android'], excluded: true, reason: '' })
    expect(v.kind).toBe('hidden')
    expect(v.reason).toBe('')
  })

  it('excluded[] 且服务端给了原因 → 原样展示说明', () => {
    const reason = '该工具需要 Android 客户端,浏览器中不可用'
    const v = notApplicableView({ client: 'pc', clients: ['android'], excluded: true, reason })
    expect(v).toMatchObject({ kind: 'explain', reason, tone: 'neutral' })
  })

  it('主列表里却带原因(例如刚被停用)→ 展示为警示分支,文案仍取服务端原文', () => {
    const reason = '工具已停用'
    const v = notApplicableView({ client: 'pc', clients: ['any-pc'], excluded: false, reason })
    expect(v.kind).toBe('blocked')
    expect(v.reason).toBe(reason)
    expect(v.tone).toBe('warn')
  })

  it('空白字符串按无文案处理', () => {
    expect(notApplicableView({ client: 'pc', excluded: true, reason: '   ' }).kind).toBe('hidden')
  })

  it('toolNotApplicable 包装:文案一字不改', () => {
    const reason = '小黄鸭抓屏后处理对手机端无效'
    const v = toolNotApplicable({ clients: ['server-local-pc'], notApplicableReason: reason }, 'android', true)
    expect(v.kind).toBe('explain')
    expect(v.reason).toBe(reason)
  })
})

describe('端适用性与端名', () => {
  it('isUsableOnClient 覆盖 all / 两端', () => {
    expect(isUsableOnClient({ clients: ['all'] }, 'android')).toBe(true)
    expect(isUsableOnClient({ clients: ['android'] }, 'pc')).toBe(false)
    expect(isUsableOnClient({ clients: ['any-pc'] }, 'pc')).toBe(true)
    expect(isUsableOnClient({ clients: ['server-local-pc'] }, 'pc')).toBe(true)
    expect(isUsableOnClient({ clients: [] }, 'pc')).toBe(false)
    // clients 缺省(旧条目 / 裁剪响应)不得当成「全部端」:没有声明就没有资格点火
    expect(isUsableOnClient({} as { clients: ClientScope[] }, 'pc')).toBe(false)
  })

  it('clientScopeLabel 有中文名,未知原样', () => {
    expect(clientScopeLabel('server-local-pc')).toBe('服务端本机')
    expect(clientScopeLabel('android')).toBe('Android')
    expect(clientScopeLabel('weird')).toBe('weird')
  })
})
