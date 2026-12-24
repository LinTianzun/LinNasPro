<script setup lang="ts">
// 滤镜面板(T05 预览 + T06 服务端烧录):
//   - 滑块 / 预设只改内存里的 CSS 预览参数(零请求、零落盘);
//   - 「应用到播放」把当前参数转成白名单 FilterSpec[] 提交服务端,由 ffmpeg 烧录成真实流,
//     成功后切到新档位播放并清空本地预览(避免 CSS 与服务端效果叠加)。
import { computed, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { ApiError } from '@/api/client'
import { qualityFilterBurn } from '@/api/modules/quality'
import {
  FILTER_PRESETS,
  FILTER_RULES,
  FILTER_WHITELIST,
  buildStreamSrc,
  clampFilterParams,
  paramsToCss,
  paramsToFilterSpecs,
  type FilterKind,
  type FilterPreset,
} from '@/lib/qualityFilters'
import { useQualityStore } from '@/stores/quality'
import { toast } from '@/stores/toast'

const props = defineProps<{ vpath: string; switching?: boolean }>()
const emit = defineEmits<{
  select: [payload: { profileId: string; src: string }]
  close: []
}>()

const quality = useQualityStore()
const busy = ref(false)

/**
 * 滤镜预设列表:优先使用服务端下发的内置预设(管理端改参数 / 新增滤镜预设后两端同步),
 * 服务端未返回(旧服务端或首次请求未完成)时回退本地 FILTER_PRESETS;首位始终保留「原图」。
 */
const displayPresets = computed<readonly FilterPreset[]>(() => {
  const remote = quality.filterPresets
  if (!remote.length) return FILTER_PRESETS
  return [FILTER_PRESETS[0], ...remote.filter((p) => p.id !== FILTER_PRESETS[0].id)]
})

/** 系统内置 / 我的预设数量(仅用于面板头部的统计文案)。 */
const systemCount = computed(() =>
  displayPresets.value.filter((p) => FILTER_PRESETS.some((x) => x.id === p.id)).length,
)
const myCount = computed(() => displayPresets.value.length - systemCount.value)

/** 当前正在播放的档位是否带烧录滤镜;带滤镜时提供「恢复原画」出口,避免只能去清晰度菜单里绕。 */
const filterApplied = computed(() => {
  const filters = (quality.currentProfile as { filters?: unknown[] } | null)?.filters
  return Array.isArray(filters) && filters.length > 0
})

function clearFilter() {
  if (busy.value || props.switching || !filterApplied.value || !props.vpath) return
  quality.resetPreviewFilters()
  emit('select', { profileId: 'original', src: buildStreamSrc(props.vpath, 'original') })
}

/**
 * 滑杆覆盖除 sharpen 外的全部规则(hue 与 vignette 都显示):
 * vignette 没有 CSS filter 等价物,预览靠播放器叠加的遮罩层(previewVignette),
 * 仍然参与「应用到播放」的服务端烧录。
 */
const panelRules = computed(() => FILTER_WHITELIST.filter((r) => r.kind !== 'sharpen'))

const hasSharpen = computed(() => FILTER_WHITELIST.some((r) => r.kind === 'sharpen'))

function display(kind: FilterKind): string {
  const rule = FILTER_RULES[kind]
  const v = quality.previewFilters[kind]
  const n = Number(v.toFixed(2))
  return rule.unit ? `${n}${rule.unit}` : String(n)
}

function onInput(kind: FilterKind, e: Event) {
  const el = e.target as HTMLInputElement
  quality.setPreviewFilter(kind, Number(el.value))
}

function reset() {
  quality.resetPreviewFilters()
}

/** 当前预览参数是否与某预设完全匹配(高亮当前预设)。 */
function matchesPreset(preset: FilterPreset): boolean {
  const want = clampFilterParams(preset.params)
  return FILTER_WHITELIST.every((r) => quality.previewFilters[r.kind] === want[r.kind])
}

const activePresetLabel = computed(() => displayPresets.value.find((p) => matchesPreset(p))?.label || '自定义')

function applyPreset(preset: FilterPreset) {
  quality.resetPreviewFilters()
  quality.setPreviewParams(preset.params)
}

function presetCss(preset: FilterPreset): string {
  return paramsToCss(preset.params)
}

async function applyBurn() {
  if (busy.value || props.switching) return
  const filters = paramsToFilterSpecs(quality.previewFilters)
  if (filters.length === 0) {
    toast('请先选择或调整滤镜', 'info')
    return
  }
  const vpathAtStart = props.vpath
  if (!vpathAtStart) return
  busy.value = true
  try {
    const res = await qualityFilterBurn(vpathAtStart, filters, 'pc')
    // 切集/关窗后旧请求返回时不得作用到新的一集。
    if (props.vpath !== vpathAtStart) return
    if (!res || res.ok === false || !res.profileId) {
      toast(res?.note || '应用滤镜失败', 'err')
      return
    }
    // url 可能是相对路径,直接用;缺失时按契约本地拼一个兜底。
    const src = res.url || buildStreamSrc(vpathAtStart, res.profileId)
    quality.resetPreviewFilters()
    // 强制刷新:若此前已有在途的 load(),它返回的是「创建滤镜之前」的档位列表,不能复用。
    await quality.load('pc', true)
    if (!quality.profiles.some((p) => p.id === res.profileId)) {
      // /available 刷新失败或尚未包含新档位:先用响应补一个最小档位信息,
      // 否则 currentProfileId 会停在旧档位,导致随后切清晰度时高亮/切换错乱。
      quality.upsertProfile({
        id: res.profileId,
        kind: 'filter',
        label: res.label?.trim() || '自定义滤镜',
        clarity: { mode: 'transcode', videoBps: 8_000_000, audioBps: 160_000, container: 'frag-mp4' },
        filters: filters.map((f) => ({ kind: f.kind, value: f.value })),
        superRes: { mode: 'off' },
        burnEnabled: res.burnEnabled ?? true,
        note: res.note ?? '',
        available: true,
      })
    }
    emit('select', { profileId: res.profileId, src })
  } catch (e) {
    const code = e instanceof ApiError ? e.code : ''
    if (code === 'profile_invalid_field') toast('滤镜参数不合法', 'err')
    else toast(e instanceof Error ? e.message : '应用滤镜失败', 'err')
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="pl__menu pl__menu--filter fp" data-testid="filter-panel" @click.stop>
    <div class="fp__head">
      <div class="fp__heading">
        <span class="fp__title">画面滤镜</span>
        <span v-if="quality.hasPreview" class="fp__badge">预览中</span>
      </div>
      <LnBtn
        variant="ghost"
        size="sm"
        class="fp__close"
        icon="x"
        aria-label="关闭滤镜"
        title="关闭"
        data-testid="filter-close"
        @click="emit('close')"
      />
    </div>
    <p class="fp__sub">与画质预设独立 · 仅改变渲染，不改动源文件</p>

    <div class="fp__stats">
      <span>系统 {{ systemCount }} 个</span>
      <i>·</i>
      <span>我的 {{ myCount }} 个</span>
      <b>当前：{{ activePresetLabel }}</b>
    </div>

    <div class="fp__presets" role="group" aria-label="滤镜预设">
      <LnBtn
        v-for="p in displayPresets"
        :key="p.id"
        variant="ghost"
        size="sm"
        class="fp__preset"
        :class="{ 'fp__preset--on': matchesPreset(p) }"
        :title="p.desc"
        :data-testid="`filter-preset-${p.id}`"
        @click="applyPreset(p)"
      >
        <span class="fp__thumb" aria-hidden="true"><i :style="presetCss(p) ? { filter: presetCss(p) } : undefined" /></span>
        <span class="fp__preset-name">{{ p.label }}</span>
      </LnBtn>
    </div>

    <div class="fp__sliders">
      <div v-for="rule in panelRules" :key="rule.kind" class="fp__row">
        <div class="fp__row-head">
          <span class="fp__label">{{ rule.label }}</span>
          <span class="fp__value">{{ display(rule.kind) }}</span>
        </div>
        <input
          class="fp__slider"
          type="range"
          :min="rule.min"
          :max="rule.max"
          :step="rule.step"
          :value="quality.previewFilters[rule.kind]"
          :aria-label="`${rule.label}预览`"
          :data-testid="`filter-${rule.kind}`"
          @input="onInput(rule.kind, $event)"
        />
      </div>
    </div>

    <div class="fp__hint fp__hint--warn" data-testid="filter-honest-note">
      滑块为网页实时预览；应用后由服务端烧录成真实流，Web / Android / 下载一致，首次稍慢。
      <template v-if="hasSharpen">锐化与暗角在烧录后生效。</template>
    </div>

    <div class="fp__actions">
      <LnBtn variant="ghost" size="sm" class="fp__clear" data-testid="filter-clear" :disabled="busy || props.switching || !filterApplied" @click="clearFilter">
        恢复原画
      </LnBtn>
      <LnBtn variant="ghost" size="sm" class="fp__reset" :disabled="!quality.hasPreview" data-testid="filter-reset" @click="reset">
        重置
      </LnBtn>
      <LnBtn
        variant="primary"
        size="sm"
        icon="check"
        class="fp__apply"
        data-testid="filter-apply"
        :loading="busy"
        :disabled="busy || props.switching || !props.vpath || !quality.hasPreview"
        @click="applyBurn"
      >
        应用到播放
      </LnBtn>
    </div>
  </div>
</template>

<style scoped>
.fp {
  position: relative;
  width: 100%;
  min-width: 280px;
  max-width: 100%;
  padding: 14px 12px 12px;
  background: var(--l-surface);
  color: var(--l-text);
}

.fp__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 0 30px 0 2px;
}
.fp__heading { display: inline-flex; align-items: center; gap: 8px; min-width: 0; }
.fp__title { font-size: var(--fs-sm); font-weight: var(--fw-semibold); color: var(--l-text); }
.fp__badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface-high));
  color: var(--l-primary);
  font-size: var(--fs-caption);
  font-weight: var(--fw-medium);
}
.fp__close.ln-btn {
  position: absolute;
  top: 8px;
  right: 8px;
  width: 28px;
  min-height: var(--icon-hit-sm);
  padding: 0;
  border-radius: var(--radius-pill);
  color: var(--l-text-dim);
}
.fp__close.ln-btn::after { display: none; }
.fp__close.ln-btn:hover:not(:disabled) {
  background: var(--l-surface-high);
  color: var(--l-text);
  transform: none;
  box-shadow: none;
}

.fp__sub {
  margin: 2px 0 8px;
  padding: 0 2px;
  font-size: var(--fs-caption);
  line-height: 1.45;
  color: var(--l-text-dim);
}

.fp__stats {
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 7px 2px 8px;
  border-top: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.fp__stats i { font-style: normal; opacity: 0.6; }
.fp__stats b {
  margin-left: auto;
  font-weight: var(--fw-medium);
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.fp__presets {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px 6px;
  padding: 4px 0 10px;
}

.fp .fp__preset.ln-btn {
  flex-direction: column;
  gap: 4px;
  height: auto;
  min-height: 0;
  padding: 4px 3px 5px;
  border-color: transparent;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--l-text-dim);
  overflow: visible;
  transition: background var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.fp .fp__preset.ln-btn::after { display: none; }
.fp .fp__preset.ln-btn:hover:not(:disabled) {
  background: var(--l-surface-high);
  border-color: transparent;
  color: var(--l-text);
  transform: none;
  box-shadow: none;
  filter: none;
}
.fp .fp__preset--on.ln-btn {
  background: var(--l-surface-high);
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 10%, var(--l-surface));
  border-color: var(--l-primary);
  color: var(--l-primary);
}
.fp__thumb {
  display: block;
  width: 100%;
  aspect-ratio: 16 / 10;
  overflow: hidden;
  border-radius: var(--radius-sm);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
}
.fp__preset--on .fp__thumb { border-color: var(--l-primary); }
.fp__thumb img, .fp__thumb i {
  display: block;
  width: 100%;
  height: 100%;
}
.fp__thumb i {
  --sw-a: #f2b077;
  --sw-b: #c56a52;
  --sw-c: #5c3c60;
  background: linear-gradient(160deg, var(--sw-a), var(--sw-b) 52%, var(--sw-c));
}
.fp__preset-name {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-caption);
  line-height: 1.25;
}

.fp__sliders {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 2px 12px;
  padding: 8px 0 4px;
  border-top: var(--stroke) solid var(--l-outline);
}
.fp__row { padding: 4px 2px 6px; }
.fp__row-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 2px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.fp__value {
  font-size: var(--fs-caption);
  font-weight: var(--fw-medium);
  color: var(--l-primary);
  font-variant-numeric: tabular-nums;
}
.fp__slider {
  display: block;
  width: 100%;
  height: 18px;
  margin: 0;
  accent-color: var(--l-primary);
  cursor: pointer;
}

.fp__hint {
  padding: 2px 2px 6px;
  font-size: var(--fs-caption);
  line-height: 1.45;
  color: var(--l-text-dim);
  white-space: normal;
}
.fp__hint--warn {
  margin: 2px 0 8px;
  padding: 7px 9px;
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface-high));
  color: var(--l-text-dim);
}

.fp__actions {
  display: flex;
  align-items: center;
  gap: 4px;
  padding-top: 10px;
  border-top: var(--stroke) solid var(--l-outline);
}
.fp .fp__clear.ln-btn,
.fp .fp__reset.ln-btn {
  flex: none;
  min-height: var(--icon-hit-sm);
  padding: 0 8px;
  border-radius: var(--radius-pill);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
}
.fp .fp__clear.ln-btn::after,
.fp .fp__reset.ln-btn::after { display: none; }
.fp .fp__clear.ln-btn:hover:not(:disabled),
.fp .fp__reset.ln-btn:hover:not(:disabled) {
  background: var(--l-surface-high);
  color: var(--l-text);
  transform: none;
  box-shadow: none;
  filter: none;
}
.fp .fp__apply.ln-btn {
  flex: 1 1 auto;
  min-width: 0;
  min-height: var(--icon-hit-sm);
  padding: 0 10px;
  border-radius: var(--radius-md);
  font-size: var(--fs-sm);
}
.fp .fp__apply.ln-btn:hover:not(:disabled) {
  transform: none;
  box-shadow: none;
}

@media (max-width: 720px) {
  .fp__presets { grid-template-columns: repeat(4, minmax(0, 1fr)); }
  .fp__sliders { gap: 2px 10px; }
}
</style>