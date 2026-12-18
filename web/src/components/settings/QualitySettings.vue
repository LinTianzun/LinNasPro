<script setup lang="ts">
// 画质增强管理(admin):档位 CRUD / 启用停用 / 全局设置 / 滤镜白名单展示。
// 诚实边界(Q8 已决定不做 AI 超分):本版本不提供 AI 超分生成入口,开关仅保留配置位;
// 保存 ai 模式的档位后在播放器里只会显示「不可用」,不做「已增强」承诺。
import { computed, onMounted, reactive, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import SettingsSection from '@/components/settings/SettingsSection.vue'
import {
  qualityAvailable,
  qualityProfileCreate,
  qualityProfileDelete,
  qualityProfiles,
  qualityProfileToggle,
  qualityProfileUpdate,
  qualitySettingsSave,
  qualitySuperResStatus,
  type ClarityMode,
  type FilterSpec,
  type PublicQualityProfile,
  type QualityClientScope,
  type QualityProfile,
  type QualityProfileInput,
  type QualitySettings,
  type SuperResMode,
  type SuperResSpec,
  type SuperResStatus,
} from '@/api/modules/quality'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'
import { useQualityStore } from '@/stores/quality'
import { askConfirm } from '@/lib/confirm'
import { fmtTime } from '@/lib/format'
import {
  FILTER_DEFAULTS,
  FILTER_KINDS,
  FILTER_WHITELIST,
  clampFilterValue,
  type FilterKind,
} from '@/lib/qualityFilters'

const auth = useAuthStore()
const quality = useQualityStore()
const isAdmin = computed(() => auth.isAdmin)

const profiles = ref<QualityProfile[]>([])
const settings = ref<QualitySettings>({ defaultProfile: 'original', allowSuperRes: false, superResCacheMB: 512 })
const publicProfiles = ref<PublicQualityProfile[]>([])
const superStatus = ref<SuperResStatus | null>(null)
const loading = ref(false)
const busy = ref(false)

const stDefault = ref('original')
const stCacheMB = ref(512)
const settingsDirty = computed(
  () => stDefault.value !== settings.value.defaultProfile || stCacheMB.value !== settings.value.superResCacheMB,
)

const ID_RE = /^[a-z0-9][a-z0-9-]{0,63}$/

const CLIENT_SCOPES: { value: QualityClientScope; label: string }[] = [
  { value: 'any-pc', label: '任意 PC' },
  { value: 'server-local-pc', label: '仅本机' },
  { value: 'android', label: 'Android' },
  { value: 'all', label: '全部客户端' },
]

const SR_MODES: { value: SuperResMode; label: string }[] = [
  { value: 'off', label: 'off(关闭)' },
  { value: 'sharpen', label: 'sharpen(锐化,非 AI)' },
  { value: 'ai', label: 'ai(AI 超分,当前不可用)' },
]

const modeOptions = [
  { value: 'transcode', label: 'transcode(转码,可限分辨率/码率)' },
  { value: 'direct', label: 'direct(直出,不转码)' },
]

// ---- 列表读 ----
async function load() {
  loading.value = true
  try {
    if (isAdmin.value) {
      const r = await qualityProfiles()
      profiles.value = r.profiles ?? []
      if (r.settings) {
        settings.value = r.settings
        stDefault.value = r.settings.defaultProfile
        stCacheMB.value = r.settings.superResCacheMB
      }
      try {
        superStatus.value = await qualitySuperResStatus()
      } catch {
        superStatus.value = null
      }
    } else {
      const r = await qualityAvailable('pc')
      publicProfiles.value = r.profiles ?? []
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取画质档位失败', 'err')
  } finally {
    loading.value = false
  }
}

onMounted(() => void load())

// 改完档位/设置后让播放器里的清晰度菜单立刻看到最新数据
function refreshPlayer() {
  void quality.load()
}

// ---- 全局设置 ----
function parseCacheMB(): number | null {
  const v = Number(stCacheMB.value)
  if (!Number.isFinite(v) || !Number.isInteger(v) || v < 0 || v > 65536) return null
  return v
}

async function saveSettings() {
  const cache = parseCacheMB()
  if (cache === null) {
    toast('超分缓存上限须为 0–65536 的整数 MB', 'err')
    return
  }
  busy.value = true
  try {
    // allowSuperRes 恒传 false:本版本允许打开会被服务端以 superres_disabled 拒绝。
    await qualitySettingsSave({ defaultProfile: stDefault.value, allowSuperRes: false, superResCacheMB: cache })
    toast('画质设置已保存', 'ok')
    await load()
    refreshPlayer()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    busy.value = false
  }
}

// ---- 档位启用/停用/删除 ----
async function toggleEnabled(p: QualityProfile) {
  const next = !p.enabled
  try {
    await qualityProfileToggle(p.id, next)
    toast(next ? `已启用「${p.label}」` : `已停用「${p.label}」`, 'ok')
    await load()
    refreshPlayer()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}

async function doDelete(p: QualityProfile) {
  if (p.id === 'original') return
  if (!(await askConfirm(`删除画质档位「${p.label}」(${p.id})?使用该档位的播放会回退到默认档。`))) return
  try {
    await qualityProfileDelete(p.id)
    toast('已删除档位', 'ok')
    await load()
    refreshPlayer()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

// ---- 新建 / 编辑弹窗 ----
const modalOpen = ref(false)
const editing = ref<QualityProfile | null>(null)
const form = reactive({
  id: '',
  label: '',
  enabled: true,
  userUsable: true,
  clients: ['any-pc', 'android'] as QualityClientScope[],
  mode: 'transcode' as ClarityMode,
  maxWidth: 0,
  maxHeight: 720,
  videoBps: 0,
  audioBps: 0,
  note: '',
})
const filterOn = reactive<Record<FilterKind, boolean>>({
  brightness: false,
  contrast: false,
  saturate: false,
  grayscale: false,
  sepia: false,
  hue: false,
  blur: false,
  vignette: false,
  sharpen: false,
})
const filterVals = reactive<Record<FilterKind, number>>({ ...FILTER_DEFAULTS })
const srMode = ref<SuperResMode>('off')
const srModel = ref('')
const srScale = ref(2)

function resetFilters(list?: FilterSpec[]) {
  for (const k of FILTER_KINDS) {
    filterOn[k] = false
    filterVals[k] = FILTER_DEFAULTS[k]
  }
  for (const f of list ?? []) {
    if (!FILTER_KINDS.includes(f.kind)) continue
    filterOn[f.kind] = true
    filterVals[f.kind] = clampFilterValue(f.kind, f.value)
  }
}

function openCreate() {
  editing.value = null
  form.id = ''
  form.label = ''
  form.enabled = true
  form.userUsable = true
  form.clients = ['any-pc', 'android']
  form.mode = 'transcode'
  form.maxWidth = 0
  form.maxHeight = 720
  form.videoBps = 0
  form.audioBps = 0
  form.note = ''
  resetFilters()
  srMode.value = 'off'
  srModel.value = ''
  srScale.value = 2
  modalOpen.value = true
}

function openEdit(p: QualityProfile) {
  editing.value = p
  form.id = p.id
  form.label = p.label
  form.enabled = p.enabled
  form.userUsable = p.userUsable
  form.clients = [...(p.clients ?? [])]
  form.mode = p.clarity?.mode === 'direct' ? 'direct' : 'transcode'
  form.maxWidth = Number(p.clarity?.maxWidth) || 0
  form.maxHeight = Number(p.clarity?.maxHeight) || 0
  form.videoBps = Number(p.clarity?.videoBps) || 0
  form.audioBps = Number(p.clarity?.audioBps) || 0
  form.note = p.note ?? ''
  resetFilters(p.filters)
  srMode.value = p.superRes?.mode ?? 'off'
  srModel.value = p.superRes?.modelId ?? ''
  srScale.value = Number(p.superRes?.scale) || 2
  modalOpen.value = true
}

function toggleClient(scope: QualityClientScope) {
  const i = form.clients.indexOf(scope)
  if (i >= 0) form.clients.splice(i, 1)
  else form.clients.push(scope)
}

function validateForm(): string {
  const id = editing.value ? editing.value.id : form.id.trim()
  if (!editing.value && id && !ID_RE.test(id)) return '档位 id 须为小写 kebab-case(字母/数字/短横线,≤64 字符)'
  if (!form.label.trim()) return '档位名称不能为空'
  if (form.label.trim().length > 80) return '档位名称过长(≤80 字)'
  if (form.note.trim().length > 500) return '档位说明过长(≤500 字)'
  if (form.clients.length === 0) return '至少选择一个客户端范围'
  if (form.mode === 'transcode') {
    const w = Number(form.maxWidth)
    const h = Number(form.maxHeight)
    if (!Number.isFinite(w) || !Number.isFinite(h) || w < 0 || h < 0 || w > 3840 || h > 3840)
      return '分辨率上限须在 0–3840 之间'
    const v = Number(form.videoBps)
    if (v !== 0 && (!Number.isFinite(v) || v < 200000 || v > 20000000))
      return '视频码率须为 0 或 200000–20000000 bps'
    const a = Number(form.audioBps)
    if (a !== 0 && (!Number.isFinite(a) || a < 32000 || a > 320000))
      return '音频码率须为 0 或 32000–320000 bps'
  }
  if (srMode.value === 'ai') {
    if (!srModel.value.trim() || !ID_RE.test(srModel.value.trim())) return '超分模型 id 须为小写 kebab-case'
    if (![2, 3, 4].includes(Number(srScale.value))) return '超分倍数须为 2/3/4'
  }
  return ''
}

function buildSuperRes(): SuperResSpec {
  if (srMode.value === 'ai') return { mode: 'ai', modelId: srModel.value.trim(), scale: Number(srScale.value) }
  if (srMode.value === 'sharpen') return { mode: 'sharpen' }
  return { mode: 'off' }
}

function buildInput(): QualityProfileInput {
  // direct = 原画直出,不缩放也不加滤镜:界面说明与提交保持一致。
  const filters: FilterSpec[] =
    form.mode === 'direct'
      ? []
      : FILTER_KINDS.filter((k) => filterOn[k]).map((k) => ({
          kind: k,
          value: clampFilterValue(k, filterVals[k]),
        }))
  const clarity =
    form.mode === 'transcode'
      ? {
          mode: 'transcode' as const,
          maxWidth: Number(form.maxWidth) || 0,
          maxHeight: Number(form.maxHeight) || 0,
          videoBps: Number(form.videoBps) || 0,
          audioBps: Number(form.audioBps) || 0,
          container: 'frag-mp4',
        }
      : { mode: 'direct' as const }
  const base: QualityProfileInput = {
    label: form.label.trim(),
    enabled: form.enabled,
    userUsable: form.userUsable,
    clients: [...form.clients],
    clarity,
    filters,
    superRes: buildSuperRes(),
    note: form.note.trim(),
  }
  if (editing.value) return { ...base, id: editing.value.id }
  const id = form.id.trim()
  return id ? { ...base, id } : base
}

async function saveProfile() {
  const err = validateForm()
  if (err) {
    toast(err, 'err')
    return
  }
  busy.value = true
  try {
    if (editing.value) await qualityProfileUpdate(buildInput() as QualityProfileInput & { id: string })
    else await qualityProfileCreate(buildInput())
    toast(editing.value ? '档位已更新' : '档位已创建', 'ok')
    modalOpen.value = false
    await load()
    refreshPlayer()
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    busy.value = false
  }
}

// ---- 展示辅助 ----
function scopeLabel(s: QualityClientScope): string {
  return CLIENT_SCOPES.find((c) => c.value === s)?.label ?? s
}

function clarityText(c: QualityProfile['clarity']): string {
  if (!c || c.mode === 'direct') return '原画直出'
  const res = c.maxWidth || c.maxHeight ? `${c.maxWidth || '?'}×${c.maxHeight || '?'}` : '不限分辨率'
  const vb = c.videoBps ? ` · 视频 ${Math.round(c.videoBps / 1000)}kbps` : ''
  const ab = c.audioBps ? ` · 音频 ${Math.round(c.audioBps / 1000)}kbps` : ''
  return `转码 ${res}${vb}${ab}`
}

function filterLabel(f: FilterSpec): string {
  const rule = FILTER_WHITELIST.find((r) => r.kind === f.kind)
  return `${rule?.label ?? f.kind} ${f.value}${rule?.unit ?? ''}`
}

function superResText(sr: SuperResSpec | undefined): string {
  if (!sr || sr.mode === 'off' || !sr.mode) return '超分:关闭'
  if (sr.mode === 'sharpen') return '超分:锐化(非 AI)'
  return `超分:AI ${sr.modelId || '?'} ×${sr.scale || '?'}(当前不可用)`
}

function defaultOptions(): { value: string; label: string; disabled?: boolean }[] {
  return profiles.value.map((p) => ({
    value: p.id,
    label: `${p.label} (${p.id})${p.enabled ? '' : ' — 已停用'}`,
    disabled: !p.enabled,
  }))
}

function statusText(): string {
  const st = superStatus.value
  if (!st || st.available === false) {
    return `AI 超分当前不可用${st?.reason ? `:${st.reason}` : ''};本版本不提供生成入口,只保留配置位。`
  }
  return 'AI 超分探测显示可用;本版本仍不提供生成入口。'
}
</script>

<template>
  <div class="qs" data-testid="quality-settings">
    <!-- 非 admin:只读展示可用档位(设置页导航通常不显示本分区,这里做防御) -->
    <template v-if="!isAdmin">
      <SettingsSection id="sec-quality-readonly" title="清晰度档位(只读)" desc="只有管理员可以修改画质档位与全局设置。">
        <p v-if="loading" class="qs__dim">加载中…</p>
        <p v-else-if="publicProfiles.length === 0" class="qs__dim">暂无可用档位。</p>
        <div v-for="p in publicProfiles" :key="p.id" class="qs__card" :data-testid="`qs-pub-${p.id}`">
          <div class="qs__card-h">
            <span class="qs__name">{{ p.label }}</span>
            <span class="qs__id">{{ p.id }}</span>
            <span class="qs__tag" :class="p.available ? 'qs__tag--ok' : 'qs__tag--off'">
              {{ p.available ? '可用' : p.reason || '不可用' }}
            </span>
          </div>
          <p class="qs__line">{{ clarityText(p.clarity) }}</p>
          <p class="qs__line">{{ superResText(p.superRes) }}</p>
          <p v-if="p.note" class="qs__dim">{{ p.note }}</p>
        </div>
      </SettingsSection>
    </template>

    <template v-else>
      <!-- 全局设置 -->
      <SettingsSection
        id="sec-quality-global"
        title="全局设置"
        desc="默认档位用于未指定 profile 的播放;AI 超分在本版本不可用,只保留配置位与缓存上限。"
      >
        <div class="qs__grid">
          <LnField label="默认档位" hint="新播放未指定档位时使用;原画档不转码">
            <LnSelect v-model="stDefault" :options="defaultOptions()" full data-testid="qs-default-profile" />
          </LnField>
          <LnField label="超分缓存上限(MB)" hint="0–65536;仅占位配置,本版本不产生超分缓存">
            <input
              v-model.number="stCacheMB"
              class="qs__num qs__num--wide"
              type="number"
              min="0"
              max="65536"
              step="1"
              data-testid="qs-sr-cache"
            >
          </LnField>
        </div>
        <div class="qs__srbox" data-testid="qs-superres">
          <label class="qs__check qs__check--disabled">
            <input type="checkbox" :checked="false" disabled>
            <span>允许 AI 超分(本版本不可用:不做 AI 超分,开关不可打开)</span>
          </label>
          <p class="qs__dim" data-testid="qs-sr-status">{{ statusText() }}</p>
        </div>
        <div class="qs__actions">
          <LnBtn
            variant="primary"
            size="sm"
            :loading="busy"
            :disabled="!settingsDirty"
            data-testid="qs-settings-save"
            @click="saveSettings"
          >保存全局设置</LnBtn>
          <LnBtn
            v-if="settingsDirty"
            variant="ghost"
            size="sm"
            @click="stDefault = settings.defaultProfile; stCacheMB = settings.superResCacheMB"
          >撤销修改</LnBtn>
        </div>
      </SettingsSection>

      <!-- 档位列表 -->
      <SettingsSection
        id="sec-quality-profiles"
        title="清晰度档位"
        :desc="`共 ${profiles.length} 个档位;original 为原画直出且不可删除/停用。`"
      >
        <div class="qs__listhead">
          <span class="qs__dim">启用状态与可见范围</span>
          <LnBtn variant="primary" size="sm" icon="plus" data-testid="qs-new-profile" @click="openCreate">
            新建档位
          </LnBtn>
        </div>
        <p v-if="loading && profiles.length === 0" class="qs__dim">加载中…</p>
        <div v-for="p in profiles" :key="p.id" class="qs__card" :data-testid="`qs-profile-${p.id}`">
          <div class="qs__card-h">
            <span class="qs__name">{{ p.label }}</span>
            <span class="qs__id">{{ p.id }}</span>
            <span class="qs__tag" :class="p.enabled ? 'qs__tag--ok' : 'qs__tag--off'">
              {{ p.enabled ? '已启用' : '已停用' }}
            </span>
            <span class="qs__tag" :class="p.userUsable ? 'qs__tag--plain' : 'qs__tag--plain'">
              {{ p.userUsable ? '普通用户可用' : '仅管理员' }}
            </span>
            <span class="qs__tag qs__tag--plain">{{ p.origin === 'builtin' ? '内置' : p.origin || 'admin' }}</span>
          </div>
          <p class="qs__line">{{ clarityText(p.clarity) }}</p>
          <p class="qs__line">
            客户端:
            <span v-for="c in p.clients" :key="c" class="qs__chip">{{ scopeLabel(c) }}</span>
          </p>
          <p class="qs__line">
            滤镜:
            <template v-if="p.filters && p.filters.length">
              <span v-for="f in p.filters" :key="f.kind" class="qs__chip">{{ filterLabel(f) }}</span>
            </template>
            <span v-else class="qs__dim">无</span>
          </p>
          <p class="qs__line">{{ superResText(p.superRes) }}</p>
          <p v-if="p.note" class="qs__dim">{{ p.note }}</p>
          <div class="qs__card-f">
            <span class="qs__dim">rev {{ p.revision }} · {{ p.updatedAt ? fmtTime(p.updatedAt) : '—' }}</span>
            <span class="qs__ops">
              <LnBtn variant="ghost" size="sm" data-testid="qs-edit" @click="openEdit(p)">编辑</LnBtn>
              <LnBtn
                v-if="p.id !== 'original'"
                variant="ghost"
                size="sm"
                :data-testid="`qs-toggle-${p.id}`"
                @click="toggleEnabled(p)"
              >{{ p.enabled ? '停用' : '启用' }}</LnBtn>
              <LnBtn
                v-if="p.id !== 'original'"
                variant="danger"
                size="sm"
                icon="trash"
                :data-testid="`qs-delete-${p.id}`"
                @click="doDelete(p)"
              >删除</LnBtn>
            </span>
          </div>
        </div>
      </SettingsSection>

      <!-- 滤镜白名单(只读文档) -->
      <SettingsSection
        id="sec-quality-filters"
        title="滤镜白名单"
        desc="服务端只接受下表中的滤镜值(保存时越界会被拒绝);网页预览与转码烧录同源,但锐化没有 CSS 等价。"
      >
        <div class="qs__ftable">
          <div class="qs__frow qs__frow--head">
            <span>滤镜</span>
            <span>取值范围</span>
            <span>CSS 预览</span>
            <span>ffmpeg 烧录</span>
          </div>
          <div v-for="r in FILTER_WHITELIST" :key="r.kind" class="qs__frow" :data-testid="`qs-filter-${r.kind}`">
            <span>{{ r.label }} <code class="qs__code">{{ r.kind }}</code></span>
            <span>{{ r.min }} – {{ r.max }}{{ r.unit || '' }}</span>
            <span>{{ r.cssFn ? '支持' : '无(仅转码生效)' }}</span>
            <code class="qs__code">{{ r.ffmpeg }}</code>
          </div>
        </div>
        <p class="qs__dim">
          网页滤镜仅为本地 CSS 预览,不写入文件;手机 / 外部播放器 / 下载的文件不带网页预览效果。
        </p>
      </SettingsSection>
    </template>

    <!-- 新建 / 编辑档位 -->
    <LnModal v-model="modalOpen" :title="editing ? `编辑档位 · ${editing.id}` : '新建画质档位'" width="640px">
      <div class="qs__form">
        <div class="qs__grid">
          <LnField label="档位 id" hint="小写 kebab-case;新建可留空由服务端生成,编辑不可改">
            <LnInput v-model="form.id" :disabled="!!editing" placeholder="如 720p" data-testid="qs-form-id" />
          </LnField>
          <LnField label="显示名称" hint="≤80 字">
            <LnInput v-model="form.label" placeholder="如 720p 流畅" data-testid="qs-form-label" />
          </LnField>
        </div>
        <div class="qs__checks">
          <label class="qs__check"><input v-model="form.enabled" type="checkbox"> 启用</label>
          <label class="qs__check"><input v-model="form.userUsable" type="checkbox"> 普通用户可用</label>
          <span class="qs__dim">客户端范围:</span>
          <label v-for="c in CLIENT_SCOPES" :key="c.value" class="qs__check">
            <input type="checkbox" :checked="form.clients.includes(c.value)" @change="toggleClient(c.value)">
            {{ c.label }}
          </label>
        </div>
        <LnField label="清晰度">
          <LnSelect v-model="form.mode" :options="modeOptions" full data-testid="qs-form-mode" />
        </LnField>
        <div v-if="form.mode === 'transcode'" class="qs__grid qs__grid--4">
          <LnField label="最大宽" hint="0=不限;≤3840">
            <input v-model.number="form.maxWidth" class="qs__num" type="number" min="0" max="3840" step="1">
          </LnField>
          <LnField label="最大高" hint="0=不限;≤3840">
            <input v-model.number="form.maxHeight" class="qs__num" type="number" min="0" max="3840" step="1">
          </LnField>
          <LnField label="视频码率(bps)" hint="0 或 200000–20000000">
            <input v-model.number="form.videoBps" class="qs__num" type="number" min="0" max="20000000" step="100000">
          </LnField>
          <LnField label="音频码率(bps)" hint="0 或 32000–320000">
            <input v-model.number="form.audioBps" class="qs__num" type="number" min="0" max="320000" step="1000">
          </LnField>
        </div>
        <p v-if="form.mode === 'transcode'" class="qs__dim">容器固定为 frag-mp4。</p>
        <p v-else class="qs__dim">direct:原画直出,不缩放、不改码率、不套滤镜(保存时会清空滤镜;仅 original 或「直出」类档位)。</p>

        <div class="qs__field">
          <p class="qs__label">滤镜(仅勾选的项会提交;越界值保存时按白名单夹取)</p>
          <div v-for="r in FILTER_WHITELIST" :key="r.kind" class="qs__filerow">
            <label class="qs__check">
              <input v-model="filterOn[r.kind]" type="checkbox" :disabled="form.mode === 'direct'" :data-testid="`qs-form-filter-${r.kind}`">
              {{ r.label }}
            </label>
            <input
              v-model.number="filterVals[r.kind]"
              class="qs__num qs__num--wide"
              type="number"
              :min="r.min"
              :max="r.max"
              :step="r.step"
              :disabled="!filterOn[r.kind]"
              :aria-label="`${r.label}值`"
            >
            <span class="qs__dim">{{ r.min }}–{{ r.max }}{{ r.unit }}{{ r.cssFn ? '' : ' · 仅转码' }}</span>
          </div>
        </div>

        <div class="qs__field">
          <p class="qs__label">超分(本版本不做 AI 超分,ai 档位在播放器里不可用)</p>
          <div class="qs__grid">
            <LnField label="超分模式">
              <LnSelect v-model="srMode" :options="SR_MODES" full data-testid="qs-form-sr-mode" />
            </LnField>
            <template v-if="srMode === 'ai'">
              <LnField label="模型 id">
                <LnInput v-model="srModel" placeholder="如 realesrgan" />
              </LnField>
              <LnField label="放大倍数" hint="2 / 3 / 4">
                <input v-model.number="srScale" class="qs__num" type="number" min="2" max="4" step="1">
              </LnField>
            </template>
          </div>
          <p v-if="srMode === 'ai'" class="qs__warn">保存后该档位会被标记为不可用(AI 超分未启用),不要期望出现「已增强」效果。</p>
        </div>

        <LnField label="档位说明(note)" hint="≤500 字;播放器清晰度菜单会原样显示">
          <LnInput v-model="form.note" placeholder="如 720p 流畅:适合手机流量" data-testid="qs-form-note" />
        </LnField>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="modalOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="busy" data-testid="qs-form-save" @click="saveProfile">
          {{ editing ? '保存修改' : '创建档位' }}
        </LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.qs { display: flex; flex-direction: column; gap: var(--sp-5); }
.qs__dim { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.6; }
.qs__grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-3); }
.qs__grid--4 { grid-template-columns: repeat(4, minmax(0, 1fr)); }
.qs__num {
  width: 100%;
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text);
  font: inherit;
  font-size: var(--fs-sm);
}
.qs__num:focus { outline: 2px solid var(--l-primary); outline-offset: 1px; }
.qs__num:disabled { opacity: 0.5; }
.qs__num--wide { width: 140px; }

.qs__srbox {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) dashed var(--l-outline);
  border-radius: var(--radius-md);
}
.qs__check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-sm);
  color: var(--l-text);
  cursor: pointer;
}
.qs__check input { accent-color: var(--l-primary); margin: 0; }
.qs__check--disabled { cursor: default; color: var(--l-text-dim); }
.qs__checks { display: flex; flex-wrap: wrap; align-items: center; gap: var(--sp-2) var(--sp-3); }
.qs__actions { display: flex; align-items: center; gap: var(--sp-2); }
.qs__listhead { display: flex; align-items: center; justify-content: space-between; }

.qs__card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
}
.qs__card-h { display: flex; flex-wrap: wrap; align-items: center; gap: var(--sp-2); }
.qs__name { font-size: var(--fs-md); font-weight: 600; color: var(--l-text); }
.qs__id { font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: var(--fs-xs); color: var(--l-text-dim); }
.qs__tag {
  padding: 1px 8px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  line-height: 1.5;
}
.qs__tag--ok { border-color: var(--l-primary); color: var(--l-primary); }
.qs__tag--off { opacity: 0.75; }
.qs__line {
  margin: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  font-size: var(--fs-sm);
  color: var(--l-text);
  line-height: 1.6;
}
.qs__chip {
  display: inline-block;
  padding: 0 6px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm, 6px);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.qs__card-f {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  margin-top: 4px;
  padding-top: var(--sp-2);
  border-top: var(--stroke) solid var(--l-outline);
}
.qs__ops { display: inline-flex; align-items: center; gap: 4px; flex-wrap: wrap; }

.qs__ftable { display: flex; flex-direction: column; overflow-x: auto; }
.qs__frow {
  display: grid;
  grid-template-columns: minmax(120px, 1fr) 120px 120px minmax(160px, 2fr);
  align-items: center;
  gap: var(--sp-2);
  padding: 6px var(--sp-2);
  font-size: var(--fs-sm);
  color: var(--l-text);
  border-bottom: var(--stroke) solid var(--l-outline);
  min-width: 560px;
}
.qs__frow--head { font-size: var(--fs-xs); font-weight: 600; color: var(--l-text-dim); }
.qs__code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  word-break: break-all;
}

.qs__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.qs__field { display: flex; flex-direction: column; gap: 6px; }
.qs__label { margin: 0; font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.qs__filerow { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.qs__filerow .qs__check { min-width: 96px; }
.qs__warn { margin: 0; font-size: var(--fs-xs); color: var(--l-danger, #e5534b); line-height: 1.6; }

@media (max-width: 720px) {
  .qs__grid,
  .qs__grid--4 { grid-template-columns: repeat(2, minmax(0, 1fr)); }
  .qs__num--wide { width: 100%; }
}
</style>
