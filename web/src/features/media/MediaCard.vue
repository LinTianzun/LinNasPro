<script setup lang="ts">
// 媒体库统一卡片:视频 / 图片 / 音乐 / 文档。
// 音乐卡使用按路径哈希生成的渐变黑胶封面(无需真实专辑图也能有稳定识别度),
// 文档卡使用纸张缩略图 + 格式徽标;动作按钮悬停浮现,命中区 ≥44px。
import { computed, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import MediaPlaceholder from './MediaPlaceholder.vue'
import { thumbUrl } from '@/api/modules/files'
import type { IndexHit, MediaType } from '@/api/modules/media'
import { fmtSize, fmtTime } from '@/lib/format'

const props = withDefaults(defineProps<{ hit: IndexHit; type: MediaType; eager?: boolean }>(), { eager: false })
const emit = defineEmits<{
  open: [h: IndexHit]
  info: [h: IndexHit]
  folder: [h: IndexHit]
  download: [h: IndexHit]
}>()

const failed = ref(false)
const ext = computed(() => props.hit.name.split('.').pop()?.toLowerCase() || '')
const isDoc = computed(() => props.type === 'doc')
const isAudio = computed(() => props.type === 'audio')
const showImg = computed(() => (props.type === 'image' || props.type === 'video') && !failed.value)
const imgSrc = computed(() => thumbUrl(props.hit.path, 360))

// 音乐卡:按路径稳定取色相(相邻卡片颜色错开,刷新 / 翻页不跳色)。
const musicPalette = computed(() => {
  let hash = 0
  for (let i = 0; i < props.hit.path.length; i++) hash = (hash * 31 + props.hit.path.charCodeAt(i)) >>> 0
  const h = hash % 360
  const h2 = (h + 38) % 360
  return {
    bg: `linear-gradient(135deg, hsl(${h} 62% 46%), hsl(${h2} 58% 28%))`,
    disc: `hsl(${h} 48% 12%)`,
    note: `hsl(${(h + 180) % 360} 90% 88%)`,
    bars: [0.35, 0.62, 0.85, 0.5, 0.72, 0.4, 0.9, 0.55],
  }
})
const docLines = [92, 100, 84, 96, 68, 88, 100, 58]
const docBadge = computed(() => (ext.value === 'markdown' ? 'MD' : ext.value.toUpperCase() || 'DOC'))
</script>

<template>
  <div class="mc" :class="[`mc--${type}`]" data-testid="media-card" @click="emit('open', hit)">
    <!-- 视频 / 图片:真实缩略图 -->
    <div v-if="type === 'video' || type === 'image'" class="mc__cover mc__cover--media">
      <img
        v-if="showImg"
        :src="imgSrc"
        :loading="eager ? 'eager' : 'lazy'"
        decoding="async"
        alt=""
        @error="failed = true"
      />
      <MediaPlaceholder v-else :type="type" :name="hit.name" />
      <span v-if="type === 'video'" class="mc__play"><LnIcon name="play" :size="24" /></span>
      <span v-else-if="type === 'image'" class="mc__viewhint"><LnIcon name="eye" :size="13" /> 查看</span>
    </div>

    <!-- 音乐:渐变黑胶封面 -->
    <div v-else-if="isAudio" class="mc__cover mc__cover--music" :style="{ background: musicPalette.bg }">
      <svg class="mc__vinyl" viewBox="0 0 120 120" aria-hidden="true">
        <circle cx="60" cy="60" r="45" :fill="musicPalette.disc" />
        <circle cx="60" cy="60" r="36" fill="none" stroke="rgba(255,255,255,.14)" stroke-width="1" />
        <circle cx="60" cy="60" r="28" fill="none" stroke="rgba(255,255,255,.12)" stroke-width="1" />
        <circle cx="60" cy="60" r="18" :fill="musicPalette.note" opacity=".92" />
        <path d="M64 48v17a5 5 0 1 1-3-4.6V51l10-2v12a5 5 0 1 1-3-4.6V46z" :fill="musicPalette.disc" />
      </svg>
      <div class="mc__wave" aria-hidden="true">
        <i v-for="(b, i) in musicPalette.bars" :key="i" :style="{ height: `${Math.round(b * 34)}px` }" />
      </div>
      <span class="mc__badge">{{ ext.toUpperCase() || 'AUDIO' }}</span>
    </div>

    <!-- 文档:纸张缩略图 + 格式徽标 -->
    <div v-else-if="isDoc" class="mc__cover mc__cover--doc">
      <div class="mc__sheet">
        <span class="mc__doc-badge">{{ docBadge }}</span>
        <div class="mc__sheet-title">{{ hit.name.replace(/\.[^.]+$/, '') }}</div>
        <div v-for="(w, i) in docLines" :key="i" class="mc__sheet-line" :style="{ width: `${w}%` }" />
        <div class="mc__sheet-foot">
          <span>{{ Math.max(1, Math.round(hit.size / 4096)) }} 页</span>
          <span>{{ docBadge }}</span>
        </div>
      </div>
      <span class="mc__doc-read"><LnIcon name="file" :size="13" /> 阅读</span>
    </div>

    <div class="mc__label">
      <span class="mc__name" :title="hit.name">{{ hit.name }}</span>
      <span class="mc__meta">
        {{ fmtSize(hit.size) }} · {{ fmtTime(hit.takenTime || hit.modTime) }}
      </span>
    </div>

    <div class="mc__ops" @click.stop>
      <LnBtn variant="ghost" size="sm" icon="info" class="mc__op" title="媒体信息" @click="emit('info', hit)" />
      <LnBtn variant="ghost" size="sm" icon="folder" class="mc__op" title="所在文件夹" @click="emit('folder', hit)" />
      <LnBtn variant="ghost" size="sm" icon="download" class="mc__op" title="下载" @click="emit('download', hit)" />
    </div>
  </div>
</template>

<style scoped>
.mc {
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  overflow: hidden;
  cursor: pointer;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  transition: border-color var(--dur-fast) var(--ease), transform var(--dur) var(--ease-out-expo),
    box-shadow var(--dur) var(--ease);
}
.mc:hover {
  border-color: var(--l-primary);
  transform: translateY(-3px);
  box-shadow: var(--sh-2);
}
@media (prefers-reduced-motion: reduce) { .mc:hover { transform: none; } }
.mc:focus-within { outline: 2px solid var(--l-primary); outline-offset: 2px; }

.mc__cover {
  position: relative;
  width: 100%;
  aspect-ratio: 16 / 10;
  overflow: hidden;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--l-surface-high);
}
.mc__cover--media img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.mc__play {
  position: absolute; inset: 0; display: grid; place-items: center;
  color: #fff;
}
.mc__play :deep(svg) {
  padding: 10px; box-sizing: content-box; border-radius: 50%;
  background: rgb(0 0 0 / 42%); backdrop-filter: blur(4px);
  transition: transform var(--dur) var(--ease-out-expo), background var(--dur-fast) var(--ease);
}
.mc:hover .mc__play :deep(svg) { transform: scale(1.08); background: rgb(0 0 0 / 58%); }
.mc__viewhint {
  position: absolute; right: 10px; bottom: 10px;
  display: inline-flex; align-items: center; gap: 4px;
  padding: 4px 9px; border-radius: var(--radius-pill);
  font-size: var(--fs-micro); font-weight: var(--fw-medium); color: #fff;
  background: rgb(0 0 0 / 50%); backdrop-filter: blur(4px);
  opacity: 0; transform: translateY(4px);
  transition: opacity var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.mc:hover .mc__viewhint, .mc:focus-within .mc__viewhint { opacity: 1; transform: translateY(0); }

/* 音乐封面 */
.mc__cover--music { overflow: hidden; }
.mc__vinyl { width: 46%; max-width: 128px; aspect-ratio: 1; filter: drop-shadow(0 8px 14px rgb(0 0 0 / 30%)); }
.mc__wave {
  position: absolute; left: 10px; bottom: 12px; display: flex; align-items: flex-end; gap: 3px; opacity: .75;
}
.mc__wave i { width: 3px; border-radius: 2px; background: rgb(255 255 255 / 82%); }
.mc__badge {
  position: absolute; top: 10px; left: 10px; padding: 2px 8px; border-radius: var(--radius-pill);
  font-size: var(--fs-micro); font-weight: 700; letter-spacing: .06em; color: #fff;
  background: rgb(0 0 0 / 34%); backdrop-filter: blur(4px);
}

/* 文档封面 */
.mc__cover--doc {
  background: var(--l-surface-high);
  background:
    radial-gradient(circle at 85% 12%, color-mix(in srgb, var(--l-primary) 16%, transparent), transparent 55%),
    var(--l-surface-high);
}
.mc__sheet {
  position: relative; width: 62%; height: 86%; max-width: 150px;
  margin-top: 8%; padding: 11px 12px 8px; overflow: hidden;
  display: flex; flex-direction: column; gap: 5px;
  border-radius: var(--radius-sm); background: #fdfcf8; color: #2a2a2a;
  box-shadow: var(--sh-ink-3);
  transform: rotate(-1.2deg);
  transition: transform var(--dur) var(--ease-out-expo);
}
.mc:hover .mc__sheet { transform: rotate(0deg) translateY(-2px); }
.mc__doc-badge {
  position: absolute; top: 8px; right: 8px; padding: 1px 6px; border-radius: var(--radius-xs);
  font-size: var(--fs-micro); font-weight: 800; letter-spacing: .04em; color: #fff; background: var(--l-primary);
}
.mc__sheet-title {
  font-size: var(--fs-micro); font-weight: 700; padding-right: 36px; line-height: 1.35; overflow: hidden;
  display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical;
}
.mc__sheet-line { height: 3px; border-radius: 2px; background: rgb(42 42 42 / 14%); }
.mc__sheet-foot {
  margin-top: auto; display: flex; justify-content: space-between;
  font-size: var(--fs-micro); color: rgb(42 42 42 / 50%);
}
.mc__doc-read {
  position: absolute; right: 10px; bottom: 10px; display: inline-flex; align-items: center; gap: 4px;
  padding: 3px 9px; border-radius: var(--radius-pill); font-size: var(--fs-xs); font-weight: 600;
  color: var(--l-text); background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  box-shadow: var(--sh-1);
}

.mc__label { display: flex; flex-direction: column; gap: 2px; padding: 10px 12px 12px; min-width: 0; }
.mc__name { font-size: var(--fs-sm); font-weight: var(--fw-semibold); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mc__meta { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.mc__ops { position: absolute; top: 8px; right: 8px; display: flex; gap: 4px; opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.mc:hover .mc__ops, .mc:focus-within .mc__ops { opacity: 1; }
.mc__op {
  width: 30px; height: 30px; padding: 0; border-radius: var(--radius-sm);
  color: #fff; background: rgb(0 0 0 / 48%); border-color: transparent;
}
.mc__op:hover { background: rgb(0 0 0 / 68%); }
.mc__op::after { content: ''; position: absolute; inset: -7px; }
.mc__preview { display: none; }
</style>