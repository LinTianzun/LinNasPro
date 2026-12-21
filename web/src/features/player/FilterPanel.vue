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

function applyPreset(preset: FilterPreset) {
  quality.resetPreviewFilters()
  quality.setPreviewParams(preset.params)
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
      <span class="fp__title">画面滤镜</span>
      <span v-if="quality.hasPreview" class="fp__badge">预览中</span>
      <div class="fp__head-actions">
        <LnBtn
          variant="ghost"
          size="sm"
          class="fp__reset"
          :disabled="!quality.hasPreview"
          data-testid="filter-reset"
          @click="reset"
        >
          重置
        </LnBtn>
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
        {{ p.label }}
      </LnBtn>
    </div>

    <div class="fp__hint fp__hint--warn" data-testid="filter-honest-note">
      滑块只在本网页预览;点「应用到播放」后由服务端 ffmpeg 烧录成真实流,Web / Android / 外部播放器 / 下载一致;
      效果接近预览、非像素级一致,首次转码稍慢。
    </div>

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
    <div v-if="hasSharpen" class="fp__hint">
      锐化没有 CSS 等价,仅在本网页外(转码烧录)生效;暗角在预览时由遮罩层叠加,烧录后写入成片。
    </div>

    <div class="fp__actions">
      <LnBtn
        variant="ghost"
        size="sm"
        class="fp__clear"
        data-testid="filter-clear"
        :disabled="busy || props.switching || !filterApplied"
        @click="clearFilter"
      >
        恢复原画
      </LnBtn>
      <LnBtn
        variant="primary"
        size="sm"
        block
        icon="film"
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
  width: min(320px, 92vw);
  min-width: 260px;
  max-width: 92vw;
  max-height: min(68vh, 520px);
  overflow-y: auto;
  padding: var(--sp-2);
  gap: 0;
  background: linear-gradient(180deg, rgba(26, 31, 40, 0.98), rgba(15, 18, 24, 0.98));
  border: 1px solid #2c3442;
  box-shadow: var(--sh-3);
}

.fp__head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 2px 2px 8px;
  border-bottom: 1px solid #262e3b;
  font-size: var(--fs-xs);
  color: #9aa4b2;
}

.fp__title {
  font-size: var(--fs-sm);
  font-weight: 700;
  color: #f0f4fa;
}

.fp__badge {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  background: rgba(110, 168, 254, 0.18);
  color: #9fc2fe;
  font-size: var(--fs-xs);
}

.fp__head-actions {
  display: flex;
  align-items: center;
  gap: 2px;
  margin-left: auto;
}

.fp .fp__reset.ln-btn,
.fp .fp__close.ln-btn {
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-2);
  color: #9aa4b2;
  font-size: var(--fs-xs);
}

.fp .fp__close.ln-btn {
  padding: 0 var(--sp-1);
}

.fp .fp__reset.ln-btn:hover:not(:disabled),
.fp .fp__close.ln-btn:hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.08);
  color: #ddd;
  transform: none;
  box-shadow: none;
  filter: none;
}

.fp .fp__reset.ln-btn::after,
.fp .fp__close.ln-btn::after {
  display: none;
}

.fp__presets {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 6px;
  padding: 10px 0 6px;
}

.fp .fp__preset.ln-btn {
  min-height: var(--icon-hit-sm);
  height: var(--icon-hit-sm);
  padding: 0 4px;
  border-color: #2b3340;
  border-radius: var(--radius-sm);
  background: rgba(255, 255, 255, 0.04);
  color: #cfd8e3;
  font-size: var(--fs-xs);
  transition: none;
}

.fp .fp__preset.ln-btn::after {
  display: none;
}

.fp .fp__preset.ln-btn:hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.1);
  transform: none;
  box-shadow: none;
  filter: none;
}

.fp .fp__preset--on.ln-btn {
  background: rgba(110, 168, 254, 0.18);
  border-color: rgba(110, 168, 254, 0.45);
  color: #9fc2fe;
}

.fp__hint {
  padding: 4px 2px;
  font-size: var(--fs-xs);
  line-height: 1.5;
  color: #9aa4b2;
  white-space: normal;
}

.fp__hint--warn {
  margin: 2px 0 6px;
  padding: 6px var(--sp-2);
  border-radius: var(--radius-sm);
  background: rgba(110, 168, 254, 0.12);
  color: #b9c6d8;
}

.fp__row {
  padding: 6px 2px 8px;
}

.fp__row-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 4px;
  font-size: var(--fs-sm);
  color: #ddd;
}

.fp__value {
  font-size: var(--fs-xs);
  color: #9aa4b2;
  font-variant-numeric: tabular-nums;
}

.fp__slider {
  display: block;
  width: 100%;
  margin: 0;
  accent-color: #6ea8fe;
  cursor: pointer;
}

.fp__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
  padding-top: 8px;
  border-top: var(--stroke) solid #2a323e;
}

.fp .fp__clear.ln-btn {
  flex: none;
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-2);
  font-size: var(--fs-xs);
}

.fp .fp__apply.ln-btn {
  flex: 1;
  min-width: 0;
  min-height: var(--icon-hit-sm);
  font-size: var(--fs-sm);
}

.fp .fp__apply.ln-btn:hover:not(:disabled) {
  transform: none;
  box-shadow: none;
}
</style>
