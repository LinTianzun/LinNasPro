<script setup lang="ts">
// 媒体库页内播放器的画质 / 滤镜入口:
//   - 直接复用全屏播放器的 QualityMenu / FilterPanel(切档只 emit 服务端确认过的 src 与 profileId,
//     由 useMediaQuality 负责保进度换流);滤镜预览 CSS 与暗角由页面播放器叠加;
//   - 浮层 Teleport 到 body 居中显示,避免被 .med__player-card{overflow:hidden} 与
//     .med__controls{backdrop-filter} 的包含块裁剪。
import { computed, ref, watch } from 'vue'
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
// 档位展示名只来自服务端 store(quality.currentLabel):这里不拼任何档位译名。
const label = computed(() => quality.currentLabel)
/** 当前档位是否带烧录滤镜:媒体库内联播放器的「滤镜」按钮同步高亮。 */
const filterApplied = computed(() => {
  const filters = (quality.currentProfile as { filters?: unknown[] } | null)?.filters
  return Array.isArray(filters) && filters.length > 0
})

function toggle(next: 'quality' | 'filter'): void {
  if (props.switching) return
  menu.value = menu.value === next ? null : next
}
function onPick(payload: { profileId: string; src: string }): void {
  menu.value = null
  emit('pick', payload)
}
function onClose(): void {
  menu.value = null
}
watch(() => props.vpath, () => { menu.value = null })
watch(() => props.switching, (v) => { if (v) menu.value = null })
</script>

<template>
  <div class="mq" data-testid="media-quality">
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
    <Teleport to="body">
      <div v-if="menu" class="mq__mask" data-testid="media-quality-pop" @click.self="menu = null">
        <div class="mq__panel">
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
    </Teleport>
  </div>
</template>

<style scoped>
.mq {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}

/* 贴合媒体库控制条的圆角胶囊:深色底、无阴影、无位移。 */
.mq .mq__btn.ln-btn {
  min-height: var(--icon-hit-sm);
  height: var(--icon-hit-sm);
  padding: 0 var(--sp-2);
  border-color: transparent;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-weight: var(--fw-medium);
  transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}

.mq .mq__btn.ln-btn::after {
  display: none;
}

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
}

.mq .mq__btn.ln-btn:disabled {
  opacity: 0.45;
}

.mq__mask {
  position: fixed;
  inset: 0;
  z-index: 1400;
  display: grid;
  place-items: center;
  padding: var(--sp-4);
  background: rgba(0, 0, 0, 0.5);
}

.mq__panel {
  max-width: 100%;
}

/* 菜单本身只有 .qm/.fp 的尺寸规则,浮层外观在全屏播放器里由 .pl__menu 提供(scoped 不外泄)。 */
.mq__panel :deep(.pl__menu) {
  position: static;
  background: rgba(20, 24, 31, 0.98);
  border: 1px solid #2a323e;
  border-radius: var(--radius-md);
}

.mq__panel :deep(.qm) {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: min(70vh, 480px);
  overflow-y: auto;
  padding: var(--sp-1);
}

.mq__panel :deep(.fp) {
  display: flex;
  flex-direction: column;
}
</style>
