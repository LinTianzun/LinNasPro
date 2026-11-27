<script setup lang="ts">
// 音乐页:音频库列表 + 播放全部 / 收藏筛选 / 三态循环 / 睡眠定时;点击进播放器(可最小化)。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { mediaList, type IndexHit } from '@/api/modules/media'
import { useAppStore } from '@/stores/app'
import { usePlayerStore, type LoopMode } from '@/stores/player'
import { useMusicStore } from '@/stores/music'
import { toast } from '@/stores/toast'
import { fmtSize } from '@/lib/format'

const app = useAppStore()
const player = usePlayerStore()
const music = useMusicStore()

const lib = ref('')
const filter = ref('')
const hits = ref<IndexHit[]>([])
const loading = ref(false)
const error = ref('')
const sleepOpen = ref(false)

const LOOP_UI: { key: LoopMode; icon: string; label: string }[] = [
  { key: 'list', icon: '⥁', label: '列表播放' },
  { key: 'one', icon: '⥂', label: '单曲循环' },
  { key: 'random', icon: '⤨', label: '随机播放' },
]

async function load() {
  loading.value = true
  error.value = ''
  try {
    // 拉全量(音频通常量级不大;分页拉取最多 20 页)
    const out: IndexHit[] = []
    for (let i = 0; i < 20; i++) {
      const r = await mediaList('audio', { lib: lib.value, sort: 'name', offset: out.length, limit: 500 })
      out.push(...r)
      if (r.length < 500) break
    }
    hits.value = out
  } catch (e) {
    error.value = e instanceof Error ? e.message : '查询失败'
  } finally {
    loading.value = false
  }
}

onMounted(() => void load())

const shown = computed(() => {
  let list = hits.value
  if (music.favOnly) list = list.filter((h) => music.isFav(h.path))
  const kw = filter.value.trim().toLowerCase()
  if (kw) list = list.filter((h) => h.name.toLowerCase().includes(kw))
  return list
})

function playAll(start = 0) {
  const list = shown.value.map((h) => ({ path: h.path, name: h.name }))
  if (list.length === 0) {
    toast('没有可播放的曲目', 'info')
    return
  }
  player.loop = music.loop
  player.play(list, start, 'audio')
}

function playOne(i: number) {
  playAll(i)
}

function toggleSleep(minutes: number) {
  if (minutes <= 0) {
    player.sleepAt = 0
    toast('已关闭睡眠定时', 'info')
  } else {
    player.sleepAt = Date.now() + minutes * 60000
    toast(`将在 ${minutes} 分钟后暂停`, 'ok')
  }
  sleepOpen.value = false
}

const sleepRemain = computed(() => {
  if (player.sleepAt <= 0) return ''
  const s = Math.max(0, Math.floor((player.sleepAt - Date.now()) / 1000))
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
})
setInterval(() => {
  if (player.sleepAt > 0) sleepRemainTick.value++
}, 1000)
const sleepRemainTick = ref(0)

const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id
</script>

<template>
  <div class="music">
    <div class="music__head">
      <div class="music__filters">
        <LnChip :active="!music.favOnly" clickable @click="music.favOnly = false">全部</LnChip>
        <LnChip :active="music.favOnly" clickable @click="music.favOnly = !music.favOnly">
          ♪ 收藏{{ music.favOnly ? '' : `(${music.favs.size})` }}
        </LnChip>
        <LnChip
          v-for="m in LOOP_UI"
          :key="m.key"
          :active="music.loop === m.key"
          clickable
          @click="music.setLoop(m.key); player.loop = m.key"
        >
          {{ m.icon }} {{ m.label }}
        </LnChip>
        <LnChip v-if="sleepRemain" active>🌙 {{ sleepRemain }}</LnChip>
      </div>
      <div class="music__tools">
        <LnInput v-model="filter" placeholder="在结果中筛选…" class="music__filter-input" />
        <select v-model="lib" class="music__select" title="按存储库筛选" @change="load()">
          <option value="">全部存储库</option>
          <option v-for="l in app.enabledLibs" :key="l.id" :value="l.id">{{ l.name }}</option>
        </select>
        <div class="music__sleep-wrap">
          <LnBtn variant="tonal" size="sm" icon="moon" @click="sleepOpen = !sleepOpen">睡眠</LnBtn>
          <div v-if="sleepOpen" class="music__sleep">
            <button class="music__sleep-item" type="button" @click="toggleSleep(0)">关闭定时</button>
            <button v-for="m in [15, 30, 45, 60]" :key="m" class="music__sleep-item" type="button" @click="toggleSleep(m)">
              {{ m }} 分钟
            </button>
            <button class="music__sleep-item" type="button" @click="toggleSleep(90)">90 分钟</button>
          </div>
        </div>
        <LnBtn variant="primary" size="sm" icon="play" @click="playAll(0)">播放全部</LnBtn>
      </div>
    </div>

    <div v-if="error" class="music__error">{{ error }}</div>
    <LnEmptyState v-if="!loading && shown.length === 0 && !error" icon="music" :title="music.favOnly ? '还没有收藏的曲目' : '还没有音频文件'" hint="点击标题左侧 ☆ 收藏;在文件浏览或媒体库也能播放音频" />
    <LnSpinner v-else-if="loading && hits.length === 0" class="music__loading" />

    <div v-else class="music__list">
      <div v-for="(h, i) in shown" :key="h.path" class="trow" @dblclick="playOne(i)">
        <button class="trow__play" type="button" title="播放" @click.stop="playOne(i)">
          <LnIcon name="play" :size="14" />
        </button>
        <span class="trow__name" :title="h.path">{{ h.name }}</span>
        <button
          class="trow__fav"
          :class="{ 'trow__fav--on': music.isFav(h.path) }"
          type="button"
          :title="music.isFav(h.path) ? '取消收藏' : '收藏'"
          @click.stop="music.toggleFav(h.path)"
        >
          {{ music.isFav(h.path) ? '★' : '☆' }}
        </button>
        <span class="trow__meta">{{ libName(h.libId) }} · {{ fmtSize(h.size) }}</span>
      </div>
    </div>

    <p v-if="shown.length > 0" class="music__hint">双击行或点 ▶ 播放;播放器可最小化到左下角继续播放</p>
  </div>
</template>

<style scoped>
.music {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
}
.music__head {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.music__filters {
  display: flex;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.music__tools {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.music__filter-input { width: 200px; }
.music__select {
  min-height: 34px;
  padding: 0 var(--sp-2);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.music__sleep-wrap { position: relative; }
.music__sleep {
  position: absolute;
  top: calc(100% + 4px);
  right: 0;
  min-width: 120px;
  padding: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  z-index: 300;
}
.music__sleep-item {
  display: block;
  width: 100%;
  min-height: 34px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.music__sleep-item:hover { background: var(--l-surface-high); }

.music__error {
  font-size: var(--fs-sm);
  color: var(--l-danger);
}
.music__loading { align-self: center; margin: var(--sp-8) 0; }
.music__list {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.trow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 46px;
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
  cursor: default;
}
.trow:hover { background: var(--l-surface-high); }
.trow__play {
  width: 30px;
  height: 30px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--l-surface-high);
  color: var(--l-primary);
  flex: none;
}
.trow__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.trow__fav {
  flex: none;
  width: 28px;
  font-size: var(--fs-lg);
  color: var(--l-outline);
}
.trow__fav--on { color: var(--l-amber); }
.trow__meta {
  flex: none;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.music__hint {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
</style>
