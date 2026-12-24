<script setup lang="ts">
// 媒体库页内播放器的画质 / 滤镜入口:
//   - 复用 QualityMenu / FilterPanel(切档只 emit 服务端确认过的 src 与 profileId);
//   - 参考控制条浮层样式:面板锚定在触发按钮正上方,不再全屏居中 + 暗色遮罩;
//   - Teleport 到全屏元素(全屏时)或 body,避免被 .med__player-card{overflow:hidden} 裁剪。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { useQualityStore } from '@/stores/quality'
import QualityMenu from '@/features/player/QualityMenu.vue'
import FilterPanel from '@/features/player/FilterPanel.vue'

const props = defineProps<{ vpath: string; switching?: boolean }>()
const emit = defineEmits<{
  pick: [payload: { profileId: string; src: string }]
}>()

const quality = useQualityStore()
const menu = ref<'quality' | 'filter' | null>(null)
const qAnchor = ref<HTMLElement | null>(null)
const fAnchor = ref<HTMLElement | null>(null)
const panelEl = ref<HTMLElement | null>(null)
const pos = ref({ left: 12, bottom: 72 })
const fullscreenEl = ref<HTMLElement | null>(null)
const teleportTo = computed<string | HTMLElement>(() => fullscreenEl.value || 'body')
const panelWidth = computed(() => (menu.value === 'filter' ? 400 : 320))
// 档位展示名只来自服务端 store(quality.currentLabel):这里不拼任何档位译名。
const label = computed(() => quality.currentLabel)
/** 当前档位是否带烧录滤镜:媒体库内联播放器的「滤镜」按钮同步高亮。 */
const filterApplied = computed(() => {
  const filters = (quality.currentProfile as { filters?: unknown[] } | null)?.filters
  return Array.isArray(filters) && filters.length > 0
})

function place(): void {
  const el = (menu.value === 'filter' ? fAnchor.value : qAnchor.value)?.getBoundingClientRect()
  if (!el) return
  const vw = window.innerWidth
  const vh = window.innerHeight
  const w = Math.min(panelWidth.value, vw - 24)
  const left = Math.max(12, Math.min(el.left + el.width / 2 - w / 2, vw - w - 12))
  const bottom = Math.max(12, vh - el.top + 12)
  pos.value = { left, bottom }
}
function toggle(next: 'quality' | 'filter'): void {
  if (props.switching) return
  if (menu.value === next) {
    menu.value = null
    return
  }
  menu.value = next
  void nextTick(place)
}
function onPick(payload: { profileId: string; src: string }): void {
  menu.value = null
  emit('pick', payload)
}
function onClose(): void {
  menu.value = null
}
function onResize(): void {
  if (menu.value) place()
}
function onFsChange(): void {
  fullscreenEl.value = (document.fullscreenElement as HTMLElement | null) || null
  if (menu.value) void nextTick(place)
}
watch(() => props.vpath, () => { menu.value = null })
watch(() => props.switching, (v) => { if (v) menu.value = null })
function onKey(e: KeyboardEvent): void {
  if (e.key === 'Escape' && menu.value) {
    e.stopImmediatePropagation()
    e.preventDefault()
    menu.value = null
  }
}
/** 点击浮层与两个触发按钮之外的任何位置关闭;触发按钮之间可直接互相切换,不会被透明遮罩吞掉。 */
function onDocPointer(e: PointerEvent): void {
  if (!menu.value) return
  const t = e.target as Node | null
  if (!t) return
  if (panelEl.value?.contains(t)) return
  if (qAnchor.value?.contains(t) || fAnchor.value?.contains(t)) return
  menu.value = null
}
onMounted(() => {
  window.addEventListener('keydown', onKey)
  window.addEventListener('resize', onResize)
  window.addEventListener('pointerdown', onDocPointer, true)
  document.addEventListener('fullscreenchange', onFsChange)
  onFsChange()
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('resize', onResize)
  window.removeEventListener('pointerdown', onDocPointer, true)
  document.removeEventListener('fullscreenchange', onFsChange)
})
</script>

<template>
  <div class="mq" data-testid="media-quality">
    <span ref="qAnchor" class="mq__anchor">
      <LnBtn
        variant="ghost"
        size="sm"
        class="mq__btn"
        :class="{ on: menu === 'quality' }"
        :title="`清晰度：${label}`"
        data-testid="media-quality-btn"
        @click="toggle('quality')"
      >
        {{ label }}
      </LnBtn>
    </span>
    <span ref="fAnchor" class="mq__anchor">
      <LnBtn
        variant="ghost"
        size="sm"
        class="mq__btn"
        :class="{ on: menu === 'filter' || filterApplied }"
        title="画面滤镜"
        data-testid="media-filter-btn"
        @click="toggle('filter')"
      >
        滤镜
      </LnBtn>
    </span>
    <Teleport :to="teleportTo">
      <Transition name="mq-pop">
        <div
          v-if="menu"
          class="mq__pop"
          data-testid="media-quality-pop"
          role="dialog"
          aria-modal="false"
          :aria-label="menu === 'quality' ? '切换清晰度' : '画面滤镜'"
        >
          <div class="mq__outside" @click="menu = null" />
          <div class="mq__panel" ref="panelEl" :class="`mq__panel--${menu}`" :style="{ left: `${pos.left}px`, bottom: `${pos.bottom}px`, width: `${panelWidth}px` }">
            <LnBtn variant="ghost" size="sm" icon="x" class="mq__close" aria-label="关闭" title="关闭 (Esc)" @click="menu = null" />
            <QualityMenu
              v-if="menu === 'quality'"
              :vpath="props.vpath"
              :switching="props.switching"
              @select="onPick"
              @close="onClose"
            />
            <FilterPanel
              v-else
              :vpath="props.vpath"
              :switching="props.switching"
              @select="onPick"
              @close="onClose"
            />
          </div>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>

<style scoped>
.mq {
  display: inline-flex;
  align-items: center;
  gap: 0;
}
.mq__anchor { display: inline-flex; }

/* 控制条文字按钮:扁平、无位移、无阴影,选中只换色 + 淡底。 */
.mq .mq__btn.ln-btn {
  min-height: var(--icon-hit-sm);
  height: 32px;
  padding: 0 8px;
  border-color: transparent;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-weight: var(--fw-medium);
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.mq .mq__btn.ln-btn::after { display: none; }
.mq .mq__btn.ln-btn:hover:not(:disabled) {
  background: var(--l-surface-high);
  color: var(--l-text);
  transform: none;
  box-shadow: none;
  filter: none;
}
.mq .mq__btn.on.ln-btn {
  color: var(--l-primary);
  background: var(--l-surface-high);
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.mq .mq__btn.ln-btn:disabled { opacity: 0.45; }

.mq__pop {
  position: fixed;
  inset: 0;
  z-index: 1400;
  pointer-events: none;
}
.mq__outside {
  position: absolute;
  inset: 0;
  pointer-events: none;
}
.mq__panel {
  position: absolute;
  pointer-events: auto;
  max-width: calc(100vw - 24px);
  max-height: min(68dvh, 580px);
  overflow: hidden;
  display: flex;
  flex-direction: column;
  border-radius: var(--radius-xl);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  box-shadow: var(--sh-3);
}
.mq__panel--filter { max-height: min(76dvh, 620px); }

.mq__close.ln-btn {
  position: absolute;
  top: 8px;
  right: 8px;
  z-index: 3;
  width: 28px;
  min-height: var(--icon-hit-sm);
  padding: 0;
  border-radius: var(--radius-pill);
  color: var(--l-text-dim);
}
.mq__close.ln-btn::after { display: none; }
.mq__close.ln-btn:hover:not(:disabled) {
  background: var(--l-surface-high);
  color: var(--l-text);
  transform: none;
  box-shadow: none;
}
/* 画质面板本身没有关闭按钮需求以外的浮层标题栏,关闭键只在滤镜面板显示,保持参考图头图干净 */
.mq__panel--quality .mq__close { display: none; }
.mq__panel--filter .mq__close { display: inline-flex; }

.mq-pop-enter-active,
.mq-pop-leave-active {
  transition: opacity var(--dur-fast) var(--ease);
}
.mq-pop-enter-active .mq__panel,
.mq-pop-leave-active .mq__panel {
  transition: transform var(--dur) var(--ease-out-expo), opacity var(--dur-fast) var(--ease);
}
.mq-pop-enter-from,
.mq-pop-leave-to { opacity: 0; }
.mq-pop-enter-from .mq__panel,
.mq-pop-leave-to .mq__panel { transform: translateY(8px) scale(0.98); opacity: 0; }

.mq__panel :deep(.pl__menu) {
  position: static;
  width: 100%;
  max-width: none;
  background: transparent;
  border: 0;
  box-shadow: none;
}
.mq__panel :deep(.qm),
.mq__panel :deep(.fp) {
  display: flex;
  flex-direction: column;
  max-height: inherit;
  overflow-y: auto;
  padding: 14px;
}
.mq__panel :deep(.fp__close) { display: none; }

@media (max-width: 720px) {
  .mq__panel { max-height: 74dvh; border-radius: var(--radius-lg); }
}
</style>