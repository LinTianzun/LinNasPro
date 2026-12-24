<script setup lang="ts">
// schema 驱动的「外置工具」动态表单(§5.1/§5.2):新建与编辑复用同一张表。
//
// 渲染规则(固定映射表,见 lib/toolsSchema.ts 的 controlForKind):
//   text → input / textarea → textarea / int → number / bool → switch
//   string-array → 标签列表 / enum → select / preset-list → 档位编辑器
// 因此「同类型新增一个工具」不需要改前端代码;服务端哪天多下发一个 kind,
// 这里会降级成只读帮助文本,而不是猜一个新控件。
//
// 两条硬约束:
//   1. builtin 条目的敏感位(type / activation.mode / activation.urlTemplate / command.*)置灰只读,
//      并把服务端的 note 原样留在表单里——用户看得见、改不了。
//   2. 前端校验只是「镜像提示」(§5.3),保存按钮可点,最终由服务端 validateEntryBySchema 判定;
//      capability 拦截标签在保存前就红字提示,但不代替服务端闸门。
import { computed, reactive, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import ToolsCapBadge from './ToolsCapBadge.vue'
import type {
  ActivationMode,
  Capability,
  FieldSchema,
  ClientScope,
  ToolEntry,
  ToolEntryInput,
  TranscodePreset,
} from '@/api/modules/tools'
import {
  MODE_LABELS,
  TRANSCODE_LIMITS,
  buildCommand,
  checkArgv,
  checkArgvItem,
  checkUrlTemplate,
  emptyEntryValue,
  emptyTranscodePreset,
  entryToFormValue,
  fieldPath,
  fieldsOf,
  formValueToInput,
  validateTranscodePresets,
  type EntryFormValue,
} from '@/lib/toolsSchema'
import { CAPABILITY_VALUES, blockingHint, capabilityBadges } from '@/lib/toolsCapabilities'
import { useToolsStore } from '@/stores/tools'

const props = defineProps<{
  modelValue: boolean
  /** 编辑既有条目;为空表示新建。 */
  entry?: ToolEntry | null
}>()

const emit = defineEmits<{
  'update:modelValue': [v: boolean]
  saved: [entry: ToolEntry]
}>()

const tools = useToolsStore()

const CLIENT_OPTIONS: { value: ClientScope; label: string; hint: string }[] = [
  { value: 'server-local-pc', label: '服务端本机', hint: '只有和服务端同一台 PC 上可用(抓屏后处理类)' },
  { value: 'any-pc', label: '任意 PC', hint: '局域网内任意电脑的浏览器可用' },
  { value: 'android', label: 'Android 客户端', hint: '只有手机客户端可用' },
  { value: 'all', label: '全部端', hint: '两端都可用' },
]

const TYPE_OPTIONS: { value: 'A' | 'B' | 'C'; label: string }[] = [
  { value: 'A', label: 'A · 本机指引(抓屏后处理)' },
  { value: 'B', label: 'B · 外部播放器深链' },
  { value: 'C', label: 'C · 服务端受限命令/转码档位' },
]

const MODE_OPTIONS: { value: ActivationMode; label: string }[] = (
  ['guide', 'deeplink', 'transcode', 'server-command'] as ActivationMode[]
).map((m) => ({ value: m, label: MODE_LABELS[m] }))

/** 默认模式:按类型给一个合理初值(A→guide / B→deeplink / C→transcode),builtin 条目沿用原模式。 */
function defaultMode(type: string, current?: string): ActivationMode {
  if (current && (['guide', 'deeplink', 'transcode', 'server-command'] as string[]).includes(current)) {
    return current as ActivationMode
  }
  if (type === 'A') return 'guide'
  if (type === 'B') return 'deeplink'
  return 'transcode'
}

const form = reactive({
  id: '',
  name: '',
  description: '',
  icon: '',
  order: 0,
  type: 'B' as 'A' | 'B' | 'C',
  clients: ['any-pc'] as ClientScope[],
  enabled: false,
  userUsable: true,
  mode: 'deeplink' as ActivationMode,
  backend: 'exec' as 'exec' | 'transcode-preset',
  binaryKey: '',
  value: emptyEntryValue('B') as EntryFormValue,
})

const saving = ref(false)
const serverError = ref('')

const isEdit = computed(() => Boolean(props.entry))
const isBuiltin = computed(() => props.entry?.source === 'builtin')
const locked = computed(() => isBuiltin.value)
/** builtin 的 command.* 整体只读;activation 里只有 mode / urlTemplate 锁。 */
const modeLocked = computed(() => locked.value)
const templateLocked = computed(() => locked.value)
const commandLocked = computed(() => locked.value)

/** 当前模式对应的表单字段(服务端 schema 权威;未加载时按内置约定兜底渲染)。 */
const schemaFields = computed<FieldSchema[]>(() => fieldsOf(tools.schema?.schemas, form.mode))

/** binaryKey 下拉选项来自 schema(enum options 或 help 里的 allowlist),用户不可填自由文本。 */
const binaryKeyField = computed<FieldSchema | undefined>(() =>
  schemaFields.value.find((f) => fieldPath(f.key) === 'command.binaryKey'),
)
const binaryKeyOptions = computed(() =>
  (binaryKeyField.value?.options ?? []).map((v) => ({ value: v, label: v })),
)

const argvField = computed<FieldSchema | undefined>(() =>
  schemaFields.value.find((f) => fieldPath(f.key) === 'command.argv'),
)
const timeoutField = computed<FieldSchema | undefined>(() =>
  schemaFields.value.find((f) => fieldPath(f.key) === 'command.timeoutMs'),
)

const useExec = computed(() => form.type === 'C' && form.backend === 'exec')
/** C·exec 不从预设一键放行(§6.2),表单里额外给红线提示。 */
const execWarning = computed(() => useExec.value)

const capBadges = computed(() => capabilityBadges(form.value.capabilities))
const capBlocking = computed(() => blockingHint(form.value.capabilities))

/** 档位逐条错误(编辑器里就地提示,而不是等保存后一次性弹)。 */
const presetErrors = computed(() => {
  const out: Record<number, string[]> = {}
  form.value.presets.forEach((p, i) => {
    const e = validateTranscodePresets([p])
    if (e.length > 0) out[i] = e
  })
  if (form.value.presets.length === 0) out[-1] = ['至少需要一个转码档位']
  const ids = form.value.presets.map((p) => (p.id ?? '').trim())
  if (new Set(ids).size !== ids.length) out[-2] = ['档位 id 不能重复']
  return out
})

const argvErrors = computed(() => checkArgv(form.value.argv, tools.schema?.placeholders?.['server-command']))
const templateCheck = computed(() => checkUrlTemplate(form.value.urlTemplate, tools.schema?.placeholders?.deeplink ?? ['streamUrl']))

function reset(): void {
  serverError.value = ''
  const e = props.entry
  if (e) {
    const act = e.activation
    form.id = e.id
    form.name = e.name ?? ''
    form.description = e.description ?? ''
    form.icon = e.icon ?? ''
    form.order = e.order ?? 0
    form.type = e.type
    form.clients = [...(e.clients ?? [])] as ClientScope[]
    form.enabled = Boolean(e.enabled)
    form.userUsable = e.userUsable !== false
    form.mode = defaultMode(e.type, act?.mode)
    form.backend = (e.command?.backend === 'exec' ? 'exec' : 'transcode-preset') as 'exec' | 'transcode-preset'
    form.binaryKey = e.command?.binaryKey ?? ''
    form.value = entryToFormValue(e)
    if (form.value.presets.length === 0 && form.mode === 'transcode') form.value.presets = [emptyTranscodePreset(0)]
  } else {
    form.id = ''
    form.name = ''
    form.description = ''
    form.icon = ''
    form.order = 0
    form.type = 'B'
    form.clients = ['any-pc']
    form.enabled = false
    form.userUsable = true
    form.mode = 'deeplink'
    form.backend = 'exec'
    form.binaryKey = ''
    form.value = emptyEntryValue('B')
  }
}

watch(
  () => [props.modelValue, props.entry] as const,
  ([open]) => {
    if (open) reset()
  },
  { immediate: true },
)

/** 切换类型时同步默认模式与必含标签(B 类必含 network-stream,A 类必含 screen-capture)。 */
function onTypeChange(t: 'A' | 'B' | 'C'): void {
  form.type = t
  if (!isEdit.value || !locked.value) form.mode = defaultMode(t, isEdit.value ? form.mode : '')
  const caps = new Set(form.value.capabilities)
  if (t === 'A') caps.add('screen-capture')
  if (t === 'B') caps.add('network-stream')
  form.value.capabilities = [...caps]
}

function toggleClient(v: ClientScope): void {
  const i = form.clients.indexOf(v)
  if (i >= 0) form.clients.splice(i, 1)
  else form.clients.push(v)
}

function toggleCapability(v: string): void {
  const caps = [...form.value.capabilities]
  const i = caps.indexOf(v as Capability)
  if (i >= 0) caps.splice(i, 1)
  else caps.push(v as Capability)
  form.value.capabilities = caps
}

function onModeChange(m: ActivationMode): void {
  form.mode = m
  if (m === 'transcode' && form.value.presets.length === 0) form.value.presets = [emptyTranscodePreset(0)]
}

// ---- 数组字段的小编辑器(guide / hotkeys / argv) ----
const draft = reactive({ guide: '', hotkeys: '', argv: '' })

function pushItem(list: string[], key: 'guide' | 'hotkeys' | 'argv'): void {
  const v = draft[key].trim()
  if (!v) return
  list.push(v)
  draft[key] = ''
}

function spliceItem(list: string[], i: number): void {
  list.splice(i, 1)
}

// ---- 档位编辑器 ----
function addPreset(): void {
  form.value.presets.push(emptyTranscodePreset(form.value.presets.length))
}

function removePreset(i: number): void {
  form.value.presets.splice(i, 1)
}

function patchPreset(i: number, key: keyof TranscodePreset, raw: string | number): void {
  const p = form.value.presets[i]
  if (!p) return
  if (key === 'maxWidth' || key === 'maxHeight' || key === 'videoBps' || key === 'audioBps') {
    const n = typeof raw === 'number' ? raw : Number(raw)
    p[key] = Number.isFinite(n) ? Math.round(n) : 0
  } else {
    ;(p[key] as string) = String(raw)
  }
}

const containerOptions = TRANSCODE_LIMITS.containers.map((c) => ({ value: c, label: c }))

/** 保存:组装提交体 → store.update / store.create;服务端校验失败把错误原样展示。 */
async function save(): Promise<void> {
  if (saving.value) return
  if (form.clients.length === 0) {
    serverError.value = '至少选择一个适用端'
    return
  }
  const id = (props.entry?.id ?? form.id).trim()
  const mode = locked.value ? defaultMode(form.type, props.entry?.activation?.mode) : form.mode
  const cmd = buildCommand(mode, form.backend, form.value)
  if (useExec.value && mode === 'server-command') {
    if (!form.binaryKey.trim()) {
      serverError.value = '受限命令必须选择一个服务端 allowlist 内的 binaryKey'
      return
    }
    cmd!.binaryKey = form.binaryKey.trim()
  }
  const input = inputOf(id, mode, cmd)
  saving.value = true
  serverError.value = ''
  try {
    const saved = isEdit.value ? await tools.update(input) : await tools.create(input)
    if (saved) {
      emit('saved', saved)
      emit('update:modelValue', false)
    }
  } catch (e) {
    // 服务端错误文案(如 tool_builtin_locked / tool_invalid_placeholder)原样展示,不自造一套提示
    serverError.value = e instanceof Error ? e.message : '保存失败'
  } finally {
    saving.value = false
  }
}

function inputOf(id: string, mode: ActivationMode, cmd: ReturnType<typeof buildCommand>): ToolEntryInput & { id: string } {
  const base = {
    id,
    type: form.type as ToolEntryInput['type'],
    clients: [...form.clients] as ToolEntryInput['clients'],
    icon: form.icon.trim() || undefined,
    description: form.description.trim() || undefined,
    order: Number.isFinite(form.order) ? form.order : 0,
    enabled: form.enabled,
    userUsable: form.userUsable,
  }
  // 提交体的组装交给 lib:属性顺序、activation 分模式组装都在那边,便于单测
  return formValueToInput(base, form.value, mode, cmd) as ToolEntryInput & { id: string }
}
</script>

<template>
  <LnModal
    :model-value="modelValue"
    :title="isEdit ? `编辑工具 · ${entry?.name || entry?.id}` : '新建外置工具'"
    width="720px"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="toolform" data-testid="tools-form">
      <p v-if="isBuiltin" class="toolform__lock">
        <LnIcon name="lock" :size="14" />
        <span>
          这是<b>预设生成的内置条目</b>:类型、激活模式、深链模板与命令参数由框架锁定,只能调整名称、说明、排序、启用状态与指引文案。
        </span>
      </p>
      <p v-if="execWarning" class="toolform__danger">
        <LnIcon name="alert" :size="14" />
        <span>C 类 exec 默认关闭,只能选择服务端 allowlist 里的 binaryKey;不从预设一键放行,也不接受任何可执行路径。</span>
      </p>

      <div class="toolform__row">
        <LnField label="条目 id" hint="小写字母/数字/短横线,创建后不可改">
          <LnInput v-model="form.id" :disabled="isEdit" data-testid="tools-form-id" />
        </LnField>
        <LnField label="名称">
          <LnInput v-model="form.name" data-testid="tools-form-name" />
        </LnField>
      </div>

      <div class="toolform__row">
        <LnField label="类型" :hint="locked ? '内置条目锁定' : ''">
          <LnSelect
            :model-value="form.type"
            :options="TYPE_OPTIONS"
            :disabled="locked"
            full
            @update:model-value="onTypeChange($event as 'A' | 'B' | 'C')"
          />
        </LnField>
        <LnField label="图标" hint="lib/icons.ts 里的图标名,留空用默认">
          <LnInput v-model="form.icon" />
        </LnField>
      </div>

      <LnField label="说明(展示在「更多」面板)">
        <LnInput v-model="form.description" />
      </LnField>

      <LnField label="适用端">
        <div class="toolform__clients">
          <label v-for="c in CLIENT_OPTIONS" :key="c.value" class="toolform__check">
            <input type="checkbox" :checked="form.clients.includes(c.value)" @change="toggleClient(c.value)" />
            <span>{{ c.label }}</span>
            <span class="toolform__hint">{{ c.hint }}</span>
          </label>
        </div>
      </LnField>

      <div class="toolform__row">
        <LnField label="排序(越小越靠前)">
          <LnInput v-model.number="form.order" />
        </LnField>
        <div class="toolform__checks">
          <label class="toolform__check">
            <input v-model="form.enabled" type="checkbox" role="switch" :aria-checked="form.enabled" />
            <span>启用</span>
          </label>
          <label class="toolform__check">
            <input v-model="form.userUsable" type="checkbox" />
            <span>普通用户可用</span>
          </label>
        </div>
      </div>

      <!-- 激活模式 -->
      <LnField label="激活模式" :hint="modeLocked ? '内置条目锁定激活模式' : '决定「更多」面板里点「使用」后发生什么'">
        <LnSelect
          :model-value="form.mode"
          :options="MODE_OPTIONS"
          :disabled="modeLocked"
          full
          @update:model-value="onModeChange($event as ActivationMode)"
        />
      </LnField>

      <!-- guide(A 类) -->
      <template v-if="form.mode === 'guide'">
        <LnField label="指引步骤" :hint="`每条 ≤512 字,最多 16 条;纯文案,不能出现路径或 exe`">
          <div class="toolform__list">
            <div v-for="(_, i) in form.value.guide" :key="`g${i}`" class="toolform__item">
              <span class="toolform__idx">{{ i + 1 }}</span>
              <LnInput v-model="form.value.guide[i]" />
              <LnBtn size="sm" variant="ghost" icon="x" @click="spliceItem(form.value.guide, i)">删除</LnBtn>
            </div>
            <div class="toolform__item">
              <LnInput v-model="draft.guide" placeholder="例如:打开 Magpie,选择「窗口捕获」" @keyup.enter="pushItem(form.value.guide, 'guide')" />
              <LnBtn size="sm" icon="plus" @click="pushItem(form.value.guide, 'guide')">添加步骤</LnBtn>
            </div>
          </div>
        </LnField>
        <LnField label="热键提示(可选)" hint="只用于展示,不注册任何全局热键">
          <div class="toolform__list">
            <div v-for="(h, i) in form.value.hotkeys" :key="`h${i}`" class="toolform__item">
              <kbd class="toolform__kbd">{{ h }}</kbd>
              <LnBtn size="sm" variant="ghost" icon="x" @click="spliceItem(form.value.hotkeys, i)">删除</LnBtn>
            </div>
            <div class="toolform__item">
              <LnInput v-model="draft.hotkeys" placeholder="例如:Ctrl+Alt+C" @keyup.enter="pushItem(form.value.hotkeys, 'hotkeys')" />
              <LnBtn size="sm" icon="plus" @click="pushItem(form.value.hotkeys, 'hotkeys')">添加热键</LnBtn>
            </div>
          </div>
        </LnField>
      </template>

      <!-- deeplink(B 类) -->
      <template v-else-if="form.mode === 'deeplink'">
        <LnField label="深链模板" :hint="templateLocked ? '内置条目锁定模板' : '整串只能使用 {streamUrl} 占位符;不允许其它插值、路径或危险字符'">
          <LnInput v-model="form.value.urlTemplate" :disabled="templateLocked" data-testid="tools-form-template" />
          <p v-if="!templateCheck.ok" class="toolform__err">{{ templateCheck.errors.join(';') }}</p>
          <p v-else class="toolform__ok">
            <LnIcon name="check" :size="13" />占位符白名单通过(服务端仍会二次校验)
          </p>
        </LnField>
      </template>

      <!-- transcode(C 类) / server-command -->
      <template v-if="form.mode === 'transcode' || (form.mode === 'server-command' && !useExec)">
        <LnField
          label="转码档位"
          :hint="`maxWidth/maxHeight ≤ ${TRANSCODE_LIMITS.side};视频码率 ${TRANSCODE_LIMITS.videoBpsMin}–${TRANSCODE_LIMITS.videoBpsMax};音频码率 ${TRANSCODE_LIMITS.audioBpsMin}–${TRANSCODE_LIMITS.audioBpsMax}`"
        >
          <div class="toolform__presets">
            <div v-for="(p, i) in form.value.presets" :key="`p${i}`" class="toolform__preset">
              <div class="toolform__row">
                <LnField label="id"><LnInput :model-value="p.id" @update:model-value="patchPreset(i, 'id', $event)" /></LnField>
                <LnField label="名称"><LnInput :model-value="p.label" @update:model-value="patchPreset(i, 'label', $event)" /></LnField>
                <LnField label="container">
                  <LnSelect
                    :model-value="p.container"
                    :options="containerOptions"
                    full
                    @update:model-value="patchPreset(i, 'container', $event as string)"
                  />
                </LnField>
              </div>
              <div class="toolform__row">
                <LnField label="最大宽"><LnInput :model-value="String(p.maxWidth)" type="text" @update:model-value="patchPreset(i, 'maxWidth', $event)" /></LnField>
                <LnField label="最大高"><LnInput :model-value="String(p.maxHeight)" type="text" @update:model-value="patchPreset(i, 'maxHeight', $event)" /></LnField>
                <LnField label="视频码率(bps)"><LnInput :model-value="String(p.videoBps)" type="text" @update:model-value="patchPreset(i, 'videoBps', $event)" /></LnField>
                <LnField label="音频码率(bps)"><LnInput :model-value="String(p.audioBps)" type="text" @update:model-value="patchPreset(i, 'audioBps', $event)" /></LnField>
              </div>
              <LnField label="说明"><LnInput :model-value="p.note" @update:model-value="patchPreset(i, 'note', $event)" /></LnField>
              <p v-if="presetErrors[i]" class="toolform__err">{{ presetErrors[i].join(';') }}</p>
              <div class="toolform__presetfoot">
                <LnBtn size="sm" variant="danger" icon="trash" @click="removePreset(i)">删除档位</LnBtn>
              </div>
            </div>
            <p v-if="presetErrors[-1]" class="toolform__err">{{ presetErrors[-1].join(';') }}</p>
            <p v-if="presetErrors[-2]" class="toolform__err">{{ presetErrors[-2].join(';') }}</p>
            <LnBtn size="sm" icon="plus" @click="addPreset">添加档位</LnBtn>
          </div>
        </LnField>
      </template>

      <!-- server-command + exec -->
      <template v-if="form.mode === 'server-command'">
        <LnField label="执行后端">
          <LnSelect
            :model-value="form.backend"
            :options="[
              { value: 'transcode-preset', label: '服务端转码档位(安全默认)' },
              { value: 'exec', label: '受限命令 exec(allowlist)' },
            ]"
            :disabled="commandLocked"
            full
            @update:model-value="form.backend = $event as 'exec' | 'transcode-preset'"
          />
        </LnField>
        <template v-if="useExec">
          <LnField label="binaryKey" :hint="binaryKeyField?.help || '只可从服务端 allowlist 选择,不能填写路径'">
            <LnSelect
              :model-value="form.binaryKey"
              :options="binaryKeyOptions"
              :disabled="commandLocked || binaryKeyOptions.length === 0"
              full
              placeholder="从 allowlist 选择"
              @update:model-value="form.binaryKey = $event as string"
            />
            <p v-if="binaryKeyOptions.length === 0" class="toolform__err">
              schema 未下发 any allowlist(schema 未加载或本版本不支持 exec),此模式暂不可保存。
            </p>
          </LnField>
          <LnField label="argv" :hint="argvField?.help || '每项是字面量或白名单占位符 {vpath}/{src}/{name}/{out};占位符必须整串出现'">
            <div class="toolform__list">
              <div v-for="(a, i) in form.value.argv" :key="`a${i}`" class="toolform__item">
                <code class="toolform__arg">{{ a }}</code>
                <span v-if="!checkArgvItem(a).ok" class="toolform__err">{{ checkArgvItem(a).errors.join(';') }}</span>
                <LnBtn size="sm" variant="ghost" icon="x" @click="spliceItem(form.value.argv, i)">删除</LnBtn>
              </div>
              <div class="toolform__item">
                <LnInput v-model="draft.argv" placeholder="{vpath}" @keyup.enter="pushItem(form.value.argv, 'argv')" />
                <LnBtn size="sm" icon="plus" @click="pushItem(form.value.argv, 'argv')">添加参数</LnBtn>
              </div>
              <p v-if="argvErrors.length > 0" class="toolform__err">{{ argvErrors.join(';') }}</p>
            </div>
          </LnField>
          <LnField label="超时(ms)" :hint="timeoutField?.help || '1000–120000'">
            <LnInput v-model.number="form.value.timeoutMs" type="text" :disabled="commandLocked" />
          </LnField>
        </template>
      </template>

      <!-- note(诚实边界,A/B/C 都有) -->
      <LnField v-if="form.mode !== 'transcode'" label="边界说明(必填)" hint="告诉用户这个工具到底做什么、有哪些前提;会原样展示在「更多」面板">
        <textarea v-model="form.value.note" class="toolform__ta" rows="3" data-testid="tools-form-note" />
      </LnField>

      <!-- 能力标签 -->
      <LnField label="能力标签" hint="第二维度的诚实边界;带红色拦截语义的标签会被服务端拒绝保存/启用">
        <div class="toolform__caps">
          <label v-for="c in CAPABILITY_VALUES" :key="c" class="toolform__check" :class="{ 'toolform__check--warn': blockingHint([c]) !== '' }">
            <input type="checkbox" :checked="form.value.capabilities.includes(c)" @change="toggleCapability(c)" />
            <ToolsCapBadge :value="c" compact />
          </label>
        </div>
        <p v-if="capBlocking" class="toolform__err" data-testid="tools-form-blocked">{{ capBlocking }}</p>
        <p v-else-if="capBadges.length > 0" class="toolform__hint">已选 {{ capBadges.length }} 个标签</p>
      </LnField>

      <p v-if="serverError" class="toolform__danger" data-testid="tools-form-error">
        <LnIcon name="alert" :size="14" /><span>{{ serverError }}</span>
      </p>
    </div>

    <template #footer>
      <LnBtn variant="ghost" @click="emit('update:modelValue', false)">取消</LnBtn>
      <LnBtn variant="primary" :loading="saving" data-testid="tools-form-save" @click="save">
        {{ isEdit ? '保存修改' : '创建' }}
      </LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.toolform { display: flex; flex-direction: column; gap: var(--sp-3); max-height: 68vh; overflow: auto; padding-right: 2px; }
.toolform__row { display: grid; grid-template-columns: repeat(auto-fit, minmax(160px, 1fr)); gap: var(--sp-3); align-items: start; }
.toolform__checks { display: flex; flex-direction: column; gap: var(--sp-1); }
.toolform__clients { display: flex; flex-direction: column; gap: var(--sp-1); }
.toolform__check {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: var(--icon-hit-sm);
  font-size: var(--fs-sm);
  cursor: pointer;
}
.toolform__check input:not([role='switch']) { width: 16px; height: 16px; accent-color: var(--l-primary); }
/* 开关:与设置页同款自绘轨道(描边 + 底色 + 滑块,不用 box-shadow 做选中态) */
.toolform__check input[role='switch'] {
  appearance: none;
  -webkit-appearance: none;
  position: relative;
  width: 38px;
  height: 21px;
  flex: none;
  margin: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-ink);
  cursor: pointer;
  transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.toolform__check input[role='switch']::after {
  content: '';
  position: absolute;
  top: 2px;
  left: 2px;
  width: 15px;
  height: 15px;
  border-radius: 50%;
  background: var(--l-text-dim);
  transition: transform var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.toolform__check input[role='switch']:checked { background: var(--l-primary); border-color: var(--l-primary); }
.toolform__check input[role='switch']:checked::after { background: var(--l-on-primary); transform: translateX(17px); }
.toolform__hint { font-size: var(--fs-caption); color: var(--l-text-dim); }
.toolform__list { display: flex; flex-direction: column; gap: var(--sp-2); }
.toolform__item { display: flex; align-items: center; gap: var(--sp-2); }
.toolform__idx { flex: none; width: 20px; color: var(--l-text-dim); font-size: var(--fs-caption); font-variant-numeric: tabular-nums; }
.toolform__kbd {
  padding: 2px 8px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xs);
  background: var(--l-surface-high);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: var(--fs-caption);
}
.toolform__arg {
  flex: 1;
  min-width: 0;
  padding: 2px 8px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xs);
  background: var(--l-surface-high);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: var(--fs-caption);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.toolform__presets { display: flex; flex-direction: column; gap: var(--sp-3); }
.toolform__preset {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.toolform__presetfoot { display: flex; justify-content: flex-end; }
.toolform__caps { display: flex; flex-wrap: wrap; gap: var(--sp-1) var(--sp-3); }
.toolform__check--warn > span { color: var(--l-danger); }
.toolform__ta {
  width: 100%;
  min-height: 76px;
  padding: var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text);
  font: inherit;
  font-size: var(--fs-sm);
  resize: vertical;
}
.toolform__ta:focus { outline: 2px solid var(--l-primary); outline: 2px solid color-mix(in srgb, var(--l-primary) 45%, transparent); outline-offset: 1px; }
.toolform__lock,
.toolform__danger,
.toolform__err,
.toolform__ok {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  font-size: var(--fs-caption);
  line-height: 1.55;
}
.toolform__lock {
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.toolform__lock b { color: var(--l-text); font-weight: var(--fw-semibold); }
.toolform__danger {
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-danger);
  border: var(--stroke);  border: var(--stroke) solid color-mix(in srgb, var(--l-danger) 40%, transparent);
  border-radius: var(--radius-sm);
  color: var(--l-danger);
}
.toolform__err { color: var(--l-danger); }
.toolform__ok { color: var(--l-success); }
</style>
