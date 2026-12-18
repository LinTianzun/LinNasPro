<template>
  <span class="media-ph" :class="`media-ph--${key}`" role="img" :aria-label="label">
    <LnIcon :name="icon" :size="iconSize" />
  </span>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import {
  mediaPlaceholderKey,
  mediaPlaceholderIcon,
  mediaPlaceholderLabel,
  type MediaPlaceholderKey,
} from './mediaPlaceholder'
import type { MediaType } from '@/api/modules/media'

const props = withDefaults(
  defineProps<{
    /** 媒体库类型(视频/图片/音频),未知传 undefined。 */
    type?: MediaType
    /** 文件名(类型未知时按扩展名兜底)。 */
    name?: string
    /** 图标尺寸,默认 30(与旧占位一致)。 */
    iconSize?: number
  }>(),
  { type: undefined, name: '', iconSize: 30 },
)

const key = computed<MediaPlaceholderKey>(() => mediaPlaceholderKey(props.type, props.name))
const icon = computed(() => mediaPlaceholderIcon(key.value))
const label = computed(() => mediaPlaceholderLabel(key.value))
</script>

<style scoped>
.media-ph {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: var(--l-text-dim);
}

/* 图片:图库山景渐变 */
.media-ph--image {
  background:
    linear-gradient(180deg, transparent 62%, rgba(0, 0, 0, 0.12) 62%),
    linear-gradient(160deg, #cfe0f0 0%, #e8d8c8 55%, #b8c8d8 100%);
}

/* 视频:胶片纹理(上下两条孔带) */
.media-ph--video {
  background:
    linear-gradient(180deg, #2a2e34 0%, #3a4048 100%);
}
.media-ph--video::before {
  content: '';
  position: absolute;
  inset: 8px;
  border: 1px dashed rgba(255, 255, 255, 0.25);
  border-radius: var(--radius-xs);
}

/* 音乐:音符/波形 */
.media-ph--audio {
  background:
    repeating-linear-gradient(
      90deg,
      transparent 0 6px,
      rgba(0, 0, 0, 0.08) 6px 8px
    ),
    linear-gradient(180deg, #e8e0f0 0%, #c8b8d8 100%);
}

/* 文件:中性 */
.media-ph--file {
  background: var(--l-surface-high);
}
</style>
