<script setup lang="ts">
// 滤镜预览面板(T05):纯浏览器 CSS filter 实时预览,只改内存状态;
// 全程不调用任何 /api(无写请求、无落盘),也不承诺手机/下载/外部播放器生效。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { FILTER_RULES, FILTER_WHITELIST, type FilterKind } from '@/lib/qualityFilters'
import { useQualityStore } from '@/stores/quality'

const quality = useQualityStore()

/** 只有存在 CSS 等价函数的项才给滑杆(目前 6 项;sharpen 无 CSS 等价)。 */
const cssRules = computed(() => FILTER_WHITELIST.filter((r) => !!r.cssFn))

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
</script>

<template>
  <div class="pl__menu pl__menu--filter fp" data-testid="filter-panel" @click.stop>
    <div class="fp__head">
      <span>滤镜预览</span>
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
    </div>
    <div class="fp__hint fp__hint--warn" data-testid="filter-honest-note">
      仅本网页预览;手机 / 外部播放器 / 下载无效
    </div>
    <div v-for="rule in cssRules" :key="rule.kind" class="fp__row">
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
      锐化没有 CSS 等价,仅在本网页外(转码烧录)生效。
    </div>
  </div>
</template>

<style scoped>
.fp {
  min-width: 232px;
  max-width: min(300px, 88vw);
  max-height: min(62vh, 460px);
  overflow-y: auto;
  padding: var(--sp-2);
  gap: 0;
}

.fp__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  color: #9aa4b2;
}

.fp .fp__reset.ln-btn {
  min-height: var(--icon-hit-sm);
  padding: 0 var(--sp-2);
  color: #9aa4b2;
  font-size: var(--fs-xs);
}

.fp .fp__reset.ln-btn:hover:not(:disabled) {
  background: rgba(255, 255, 255, 0.08);
  color: #ddd;
  transform: none;
  box-shadow: none;
  filter: none;
}

.fp .fp__reset.ln-btn::after {
  display: none;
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
</style>
