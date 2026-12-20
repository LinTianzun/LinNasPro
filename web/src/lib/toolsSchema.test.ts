import { describe, expect, it } from 'vitest'
import type { FieldSchema, ToolEntry, ToolPreset, TranscodePreset } from '@/api/modules/tools'
import {
  buildCommand,
  checkArgv,
  checkArgvItem,
  checkTextArray,
  checkUrlTemplate,
  controlForKind,
  emptyEntryValue,
  emptyTranscodePreset,
  entryIsPartiallyLocked,
  entryToFormValue,
  extractPlaceholders,
  fieldPath,
  fieldsOf,
  firstError,
  flattenErrors,
  formValueToInput,
  hasErrors,
  hasPathEscape,
  isMode,
  isSensitivePath,
  MODE_LABELS,
  placeholdersFor,
  presetToFormValue,
  TRANSCODE_LIMITS,
  unknownPlaceholders,
  validateEntry,
  validateTranscodePreset,
  validateTranscodePresets,
} from './toolsSchema'

describe('§5.2 kind → 控件映射(固定表)', () => {
  it('七种 kind 各映射到约定的控件', () => {
    const table = {
      text: 'input',
      textarea: 'textarea',
      int: 'number',
      bool: 'switch',
      'string-array': 'chips',
      enum: 'select',
      'preset-list': 'preset-list',
    } as const
    for (const [kind, control] of Object.entries(table)) {
      expect(controlForKind(kind)).toBe(control)
    }
  })

  it('表外 kind 降级为 readonly,不臆造新控件', () => {
    expect(controlForKind('color-picker')).toBe('readonly')
    expect(controlForKind('')).toBe('readonly')
    expect(controlForKind(undefined)).toBe('readonly')
  })
})

describe('§3.5 builtin 敏感字段锁', () => {
  it('builtin 只锁 type / activation.mode / urlTemplate / command.*', () => {
    for (const p of ['type', 'activation.mode', 'activation.urlTemplate', 'command', 'command.argv', 'command.presets']) {
      expect(isSensitivePath(p, 'builtin')).toBe(true)
    }
    for (const p of ['name', 'description', 'enabled', 'activation.guide', 'activation.hotkeys', 'activation.note']) {
      expect(isSensitivePath(p, 'builtin')).toBe(false)
    }
  })

  it('user 条目没有任何锁定字段', () => {
    expect(isSensitivePath('command.argv', 'user')).toBe(false)
    expect(entryIsPartiallyLocked({ source: 'user' })).toBe(false)
    expect(entryIsPartiallyLocked({ source: 'builtin' })).toBe(true)
    // 缺 source 一律视为 user(向后兼容,与设计稿 §7.2 一致):不锁
    expect(entryIsPartiallyLocked({ source: undefined })).toBe(false)
  })
})

describe('占位符白名单', () => {
  it('B 类只有 {streamUrl},C·exec 是四个', () => {
    expect(placeholdersFor('deeplink')).toEqual(['streamUrl'])
    expect(placeholdersFor('server-command')).toEqual(['vpath', 'src', 'name', 'out'])
    expect(placeholdersFor('guide')).toEqual([])
  })

  it('服务端下发的 placeholders 优先于本地兜底', () => {
    expect(placeholdersFor('deeplink', { deeplink: ['streamUrl', 'ticket'] })).toEqual(['streamUrl', 'ticket'])
    expect(placeholdersFor('deeplink', { deeplink: [] })).toEqual(['streamUrl'])
  })

  it('extractPlaceholders / unknownPlaceholders 保持顺序并去重未知项', () => {
    expect(extractPlaceholders('vlc://x?u={streamUrl}&t={streamUrl}')).toEqual(['streamUrl', 'streamUrl'])
    expect(unknownPlaceholders('a{streamUrl}b{evil}{evil}', ['streamUrl'])).toEqual(['evil'])
    // 嵌套花括号不是合法占位符:内层 `{c}` 被识别为未知占位符(服务端同样拒绝)
    expect(unknownPlaceholders('a{b{c}}d', ['streamUrl'])).toEqual(['c'])
  })

  it('深链模板:允许整串 {streamUrl} 或无占位符,拒绝其它插值', () => {
    expect(checkUrlTemplate('mpv://{streamUrl}').ok).toBe(true)
    expect(checkUrlTemplate('potplayer://{streamUrl}').ok).toBe(true)
    expect(checkUrlTemplate('https://host/api/stream?p=').ok).toBe(true)
    const bad = checkUrlTemplate('vlc://{streamUrl}?t={ticket}')
    expect(bad.ok).toBe(false)
    expect(bad.errors.join()).toContain('{ticket}')
    expect(checkUrlTemplate('').ok).toBe(false)
  })

  it('深链模板:拒绝 shell 元字符、..、绝对路径与伪协议', () => {
    expect(checkUrlTemplate('vlc://{streamUrl};rm -rf /').ok).toBe(false)
    expect(checkUrlTemplate('vlc://{streamUrl}`id`').ok).toBe(false)
    expect(checkUrlTemplate('vlc://../{streamUrl}').ok).toBe(false)
    expect(checkUrlTemplate('javascript:alert(1)').ok).toBe(false)
    expect(checkUrlTemplate('C:\\tools\\vlc.exe {streamUrl}').ok).toBe(false)
  })

  it('hasPathEscape 覆盖穿越 / 盘符 / UNC', () => {
    expect(hasPathEscape('../etc')).toBe(true)
    expect(hasPathEscape('C:/x')).toBe(true)
    expect(hasPathEscape('\\\\host\\share')).toBe(true)
    expect(hasPathEscape('vlc://{streamUrl}')).toBe(false)
  })
})

describe('C·exec argv 校验(镜像服务端净化规则)', () => {
  it('字面量与白名单占位符整串可用', () => {
    expect(checkArgvItem('--no-gui').ok).toBe(true)
    expect(checkArgvItem('{vpath}').ok).toBe(true)
    expect(checkArgvItem('{out}').ok).toBe(true)
  })

  it('占位符只能整串出现且必须命中白名单', () => {
    expect(checkArgvItem('{vpath}.tmp').errors.join()).toContain('整串')
    expect(checkArgvItem('{unknown}').errors.join()).toContain('不在白名单')
  })

  it('拒绝 shell 元字符 / 穿越 / 绝对路径 / -- 用户值 / 超长单项', () => {
    expect(checkArgvItem('a;b').ok).toBe(false)
    expect(checkArgvItem('$(id)').ok).toBe(false)
    expect(checkArgvItem('../x').ok).toBe(false)
    expect(checkArgvItem('D:\\x.exe').ok).toBe(false)
    expect(checkArgvItem('--').ok).toBe(false)
    expect(checkArgvItem('x'.repeat(513)).ok).toBe(false)
  })

  it('argv 整体:非空 + 总长 ≤ 4096', () => {
    expect(checkArgv([]).join()).toContain('至少')
    expect(checkArgv(['--a', '{vpath}'])).toEqual([])
    const many = Array.from({ length: 10 }, () => 'x'.repeat(500))
    expect(checkArgv(many).join()).toContain('总长度')
  })
})

describe('转码档位上限(§5.1)', () => {
  const good: TranscodePreset = {
    id: 'p720',
    label: '720p',
    maxWidth: 1280,
    maxHeight: 720,
    videoBps: 2_500_000,
    audioBps: 128_000,
    container: 'frag-mp4',
    note: '',
  }

  it('合法档位通过', () => {
    expect(validateTranscodePreset(good)).toEqual([])
    expect(validateTranscodePresets([good])).toEqual([])
  })

  it('边长 / 码率 / container 越界被拒', () => {
    expect(validateTranscodePreset({ ...good, maxWidth: 4000 }).join()).toContain(String(TRANSCODE_LIMITS.side))
    expect(validateTranscodePreset({ ...good, maxHeight: 0 }).join()).toContain('最大高度')
    expect(validateTranscodePreset({ ...good, videoBps: 50_000 }).join()).toContain('视频码率')
    expect(validateTranscodePreset({ ...good, videoBps: 30_000_000 }).join()).toContain('视频码率')
    expect(validateTranscodePreset({ ...good, audioBps: 800_000 }).join()).toContain('音频码率')
    expect(validateTranscodePreset({ ...good, container: 'mp4' }).join()).toContain('container')
    expect(validateTranscodePreset({ ...good, id: 'Bad ID' }).join()).toContain('档位 id')
  })

  it('档位列表非空且 id 唯一', () => {
    expect(validateTranscodePresets([]).join()).toContain('至少')
    expect(validateTranscodePresets([good, { ...good }]).join()).toContain('不能重复')
  })

  it('emptyTranscodePreset 自带合法值', () => {
    expect(validateTranscodePreset(emptyTranscodePreset(0))).toEqual([])
  })
})

describe('A 类纯文案字段', () => {
  it('至少一条、最多 16 条、单条 ≤512', () => {
    expect(checkTextArray([], '指引步骤').join()).toContain('至少')
    expect(checkTextArray([' ', ''], '指引步骤').join()).toContain('至少')
    expect(checkTextArray(Array.from({ length: 17 }, (_, i) => `第${i}步`), '指引步骤').join()).toContain('16')
    expect(checkTextArray(['x'.repeat(513)], '指引步骤').join()).toContain('512')
    expect(checkTextArray(['打开 Magpie 选择窗口捕获'], '指引步骤')).toEqual([])
  })
})

describe('条目级镜像校验 validateEntry', () => {
  it('deeplink:模板必须用 {streamUrl} 且 note 必填', () => {
    const v = { ...emptyEntryValue('B'), name: 'mpv', urlTemplate: 'mpv://{streamUrl}', note: '链接含短时效票据' }
    expect(validateEntry(v, { type: 'B', mode: 'deeplink' })).toEqual({})
    const errs = validateEntry({ ...v, urlTemplate: 'mpv://{bad}', note: '' }, { type: 'B', mode: 'deeplink' })
    expect(firstError(errs, 'activation.urlTemplate')).toContain('{bad}')
    expect(firstError(errs, 'activation.note')).toContain('凭据')
  })

  it('guide:空指引 + 空 note 都报错', () => {
    const errs = validateEntry({ ...emptyEntryValue('A') }, { type: 'A', mode: 'guide' })
    expect(firstError(errs, 'activation.guide')).toContain('至少')
    expect(firstError(errs, 'activation.note')).toContain('边界说明')
  })

  it('transcode / exec 走各自的字段', () => {
    const errs = validateEntry({ ...emptyEntryValue('C'), name: 'x', presets: [] }, { type: 'C', mode: 'transcode' })
    expect(firstError(errs, 'command.presets')).toContain('至少')
    const execErr = validateEntry(
      { ...emptyEntryValue('C'), name: 'x', argv: ['{vpath};id'], timeoutMs: 500 },
      { type: 'C', mode: 'server-command', commandBackend: 'exec' },
    )
    expect(firstError(execErr, 'command.argv')).toContain('shell')
    expect(firstError(execErr, 'command.timeoutMs')).toContain('1000')
  })

  it('拦截标签直接拦在保存前(镜像服务端)', () => {
    const errs = validateEntry(
      { ...emptyEntryValue('B'), name: 'aria2c', note: 'x', capabilities: ['network-stream', 'new-runtime-dep'] },
      { type: 'B', mode: 'deeplink' },
    )
    expect(firstError(errs, 'capabilities')).toContain('new-runtime-dep')
  })

  it('flat 辅助函数', () => {
    const errs = { a: ['1', '2'], b: ['3'] }
    expect(hasErrors(errs)).toBe(true)
    expect(hasErrors({})).toBe(false)
    expect(flattenErrors(errs)).toHaveLength(3)
    expect(firstError(errs, 'missing')).toBe('')
  })
})

describe('表单初值 / 预设 / 提交体', () => {
  const entry: ToolEntry = {
    id: 'mpv-deeplink',
    name: 'mpv',
    type: 'B',
    clients: ['any-pc'],
    enabled: true,
    description: '外部播放器',
    order: 10,
    userUsable: true,
    activation: { mode: 'deeplink', urlTemplate: 'mpv://{streamUrl}', note: '链接短时效' },
    revision: 3,
    updatedAt: 1_700_000_000,
    source: 'builtin',
    presetId: 'mpv',
    presetVersion: 1,
    capabilities: ['network-stream'],
  }

  it('entryToFormValue → formValueToInput 往返保留用户可改字段', () => {
    const v = entryToFormValue(entry)
    expect(v.urlTemplate).toBe('mpv://{streamUrl}')
    expect(v.capabilities).toEqual(['network-stream'])
    const input = formValueToInput(
      { id: entry.id, type: entry.type, clients: entry.clients, icon: entry.icon, description: entry.description, order: entry.order, enabled: entry.enabled, userUsable: entry.userUsable },
      v,
      'deeplink',
    )
    expect(input.id).toBe('mpv-deeplink')
    expect(input.activation).toEqual({ mode: 'deeplink', urlTemplate: 'mpv://{streamUrl}', note: '链接短时效' })
    expect(input.command).toBeUndefined()
    expect('revision' in input).toBe(false)
  })

  it('guide 条目构造 activation.guide/hotkeys/note', () => {
    const v = { ...emptyEntryValue('A'), name: 'Magpie', guide: [' 打开 Magpie ', ''], hotkeys: ['Ctrl+Alt+C'], note: '只抓屏' }
    const input = formValueToInput({ id: 'magpie', type: 'A', clients: ['server-local-pc'] }, v, 'guide')
    expect(input.activation.guide).toEqual(['打开 Magpie'])
    expect(input.activation.hotkeys).toEqual(['Ctrl+Alt+C'])
    expect(input.activation.note).toBe('只抓屏')
  })

  it('buildCommand 按模式与后端分派', () => {
    const v = { ...emptyEntryValue('C'), presets: [emptyTranscodePreset(0)], argv: ['--x', '{vpath}'], timeoutMs: 5000 }
    expect(buildCommand('transcode', undefined, v)?.backend).toBe('transcode-preset')
    expect(buildCommand('server-command', 'exec', v)).toEqual({ backend: 'exec', argv: ['--x', '{vpath}'], timeoutMs: 5000 })
    expect(buildCommand('server-command', 'transcode-preset', v)?.backend).toBe('transcode-preset')
    expect(buildCommand('deeplink', undefined, v)).toBeUndefined()
  })

  it('presetToFormValue 不含任何路径 / exe 字段', () => {
    const preset: ToolPreset = {
      id: 'potplayer',
      presetVersion: 2,
      name: 'PotPlayer',
      type: 'B',
      clients: ['any-pc'],
      activationTemplate: { mode: 'deeplink', urlTemplate: 'potplayer://{streamUrl}', note: '需已安装 PotPlayer' },
      defaultNote: '仅提供深链模板,不捆绑程序',
      riskLevel: 'low',
      capabilities: ['network-stream', 'needs-client-app'],
      builtinEnabled: false,
    }
    const v = presetToFormValue(preset)
    expect(v.urlTemplate).toBe('potplayer://{streamUrl}')
    expect(v.capabilities).toEqual(['network-stream', 'needs-client-app'])
    expect(JSON.stringify(v)).not.toMatch(/\.exe|C:\\\\/)
  })

  it('fieldsOf 未加载 schema 时返回空数组', () => {
    const schemas = [{ mode: 'deeplink' as const, fields: [{ key: 'activation.urlTemplate', label: '深链模板', kind: 'text' as const, required: true }] }]
    expect(fieldsOf(schemas, 'deeplink')).toHaveLength(1)
    expect(fieldsOf(undefined, 'deeplink')).toEqual([])
  })

  it('fieldPath 与 isMode / MODE_LABELS', () => {
    expect(fieldPath('activation.urlTemplate')).toBe('activation.urlTemplate')
    expect(fieldPath('command.argv')).toBe('command.argv')
    expect(fieldPath('guide')).toBe('activation.guide')
    expect(fieldPath('name')).toBe('name')
    expect(isMode('guide')).toBe(true)
    expect(isMode('magic')).toBe(false)
    expect(MODE_LABELS.deeplink).toContain('深链')
  })

  it('FieldSchema 数据可被映射表消费(int 字段 → number 控件)', () => {
    const f: FieldSchema = { key: 'command.timeoutMs', label: '超时', kind: 'int', required: false, min: 1000, max: 120000, help: '毫秒' }
    expect(controlForKind(f.kind)).toBe('number')
  })
})
