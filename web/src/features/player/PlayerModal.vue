<script setup lang="ts">
// 播放器弹窗:视频(/api/stream 自动判定直连或转码)与音频(/api/raw)。
// 断点续播(本地 + 服务端取较新)、外挂字幕、倍速、画中画、键盘快捷键、自动连播。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { usePlayerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { rawUrl, thumbUrl } from '@/api/modules/files'
import { subtitleList, playbackGet, playbackSet, type SubTrack } from '@/api/modules/media'
import { streamUrl, withToken } from '@/api/client'
import { loadLocalPos, resumePosition, saveLocalPos, shouldClear, shouldSave } from '@/lib/playerKit'
import { clampRate, SPEEDS, stepRate } from '@/lib/playerRate'
import { useMusicStore } from '@/stores/music'
import * as engine from '@/lib/audioEngine'

const player = usePlayerStore()
const music = useMusicStore()

// R23:循环三态改用内联 SVG(LnIcon),图标名须在 lib/icons.ts 注册。
const LOOP_META: Record<string, { icon: string; label: string }> = {
  list: { icon: 'repeat', label: '列表播放(点击切换单曲循环)' },
  one: { icon: 'repeat-1', label: '单曲循环(点击切换随机播放)' },
  random: { icon: 'shuffle', label: '随机播放(点击切换列表播放)' },
}
const loopIcon = computed(() => LOOP_META[player.loop].icon)
const loopLabel = computed(() => LOOP_META[player.loop].label)
function cycleLoop() {
  const order: ('list' | 'one' | 'random')[] = ['list', 'one', 'random']
  const next = order[(order.indexOf(player.loop) + 1) % order.length]
  player.loop = next
  music.setLoop(next)
}

const videoEl = ref<HTMLVideoElement | null>(null)
const stageEl = ref<HTMLElement | null>(null)
const playing = ref(false)
const currentTime = ref(0)
const duration = ref(0)
const volume = ref(1)
const muted = ref(false)
const rate = ref(1)
const tracks = ref<SubTrack[]>([])
const activeTrack = ref(0)
const rateOpen = ref(false)
/** 选集面板:范围由打开播放时的列表决定(文件夹 / 整个媒体库) */
const epOpen = ref(false)
const epThumbFailed = ref(new Set<string>())

function pickEpisode(i: number) {
  if (i === player.index) {
    epOpen.value = false
    return
  }
  player.index = i
  epOpen.value = false
}

// SPEEDS 统一由 lib/playerRate 提供:菜单与 [ / ] 步进共用同一份预设(R21)。

const isVideo = computed(() => player.mode === 'video')
const cur = computed(() => player.current)
/** 当前文件所在目录(虚拟路径的父级),标题栏副标题展示 */
const curDir = computed(() => {
  const p = cur.value?.path ?? ''
  const idx = p.lastIndexOf('/')
  return idx > 0 ? p.slice(0, idx) : '/'
})

// ---------- 浮窗(可拖动 / 缩放) ----------
const floatStyle = computed(() => {
  if (!player.floating) return {}
  const r = player.floatRect
  return { left: r.x + 'px', top: r.y + 'px', width: r.w + 'px', height: r.h + 'px' }
})
let dragState: { x: number; y: number } | null = null
function onDragStart(e: PointerEvent) {
  if (!player.floating) return
  if ((e.target as HTMLElement).closest('button')) return
  const r = player.floatRect
  dragState = { x: e.clientX - r.x, y: e.clientY - r.y }
  window.addEventListener('pointermove', onDragMove)
  window.addEventListener('pointerup', onDragEnd)
}
function onDragMove(e: PointerEvent) {
  if (!dragState) return
  player.setFloatRect({ x: e.clientX - dragState.x, y: e.clientY - dragState.y })
}
function onDragEnd() {
  dragState = null
  window.removeEventListener('pointermove', onDragMove)
  window.removeEventListener('pointerup', onDragEnd)
}
let resizeState: { sx: number; sy: number; sw: number; sh: number } | null = null
function onResizeStart(e: PointerEvent) {
  e.preventDefault()
  e.stopPropagation()
  const r = player.floatRect
  resizeState = { sx: e.clientX, sy: e.clientY, sw: r.w, sh: r.h }
  window.addEventListener('pointermove', onResizeMove)
  window.addEventListener('pointerup', onResizeEnd)
}
function onResizeMove(e: PointerEvent) {
  if (!resizeState) return
  player.setFloatRect({ w: resizeState.sw + (e.clientX - resizeState.sx), h: resizeState.sh + (e.clientY - resizeState.sy) })
}
function onResizeEnd() {
  resizeState = null
  window.removeEventListener('pointermove', onResizeMove)
  window.removeEventListener('pointerup', onResizeEnd)
}
function onVideoDblClick() {
  if (player.floating) {
    player.toggleFloating()
    return
  }
  toggleFullscreen()
}
function stopFloatListeners() {
  dragState = null
  resizeState = null
  window.removeEventListener('pointermove', onDragMove)
  window.removeEventListener('pointerup', onDragEnd)
  window.removeEventListener('pointermove', onResizeMove)
  window.removeEventListener('pointerup', onResizeEnd)
}

// 音频态:引擎是单一事实源,把它的状态同步到本地显示 ref(模板与控制函数共读)。
watch(
  [engine.playing, engine.currentTime, engine.duration, engine.volume, engine.muted],
  ([p, t, d, v, m]) => {
    if (isVideo.value) return
    playing.value = p
    currentTime.value = t
    duration.value = d
    volume.value = v
    muted.value = m
  },
  { immediate: true },
)
const src = computed(() => {
  if (!cur.value) return ''
  if (cur.value.src) return cur.value.src
  if (isVideo.value) return streamUrl(`/api/stream?vpath=${encodeURIComponent(cur.value.path)}`)
  return rawUrl(cur.value.path)
})

function fmtClock(s: number): string {
  if (!Number.isFinite(s) || s < 0) return '0:00'
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = Math.floor(s % 60)
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${m}:${String(sec).padStart(2, '0')}`
}

// ---------- 换源与恢复 ----------
let saveTimer: number | null = null

watch(
  () => [player.open, player.index, player.mode] as const,
  async ([open]) => {
    if (!open || !cur.value) return
    tracks.value = []
    activeTrack.value = 0
    currentTime.value = 0
    duration.value = 0
    if (!isVideo.value) {
      // 音频换源/续播由 audioController 统一驱动 audioEngine,这里不重复加载。
      return
    }
    if (cur.value.src) {
      // 直链来源(保险箱):不查字幕/服务端进度,直接播放。
      await nextTick()
      const el = videoEl.value
      if (el) {
        el.playbackRate = rate.value
        const onMeta = () => {
          duration.value = el.duration || 0
          void el.play().catch(() => {})
          el.removeEventListener('loadedmetadata', onMeta)
        }
        if (el.readyState >= 1) onMeta()
        else el.addEventListener('loadedmetadata', onMeta)
      }
      return
    }
    {
      // 字幕列表
      try {
        tracks.value = await subtitleList(cur.value.path)
      } catch {
        tracks.value = []
      }
      // 断点续播:本地 + 服务端取较新
      const vp = cur.value.path
      const local = loadLocalPos(vp)
      let remote = null as Awaited<ReturnType<typeof playbackGet>> | null
      try {
        remote = await playbackGet(vp)
      } catch {
        remote = null
      }
      await nextTick()
      const el = videoEl.value
      if (el) {
        el.playbackRate = rate.value
        const onMeta = () => {
          duration.value = el.duration || 0
          const pos = resumePosition(local, remote, el.duration || 0)
          if (pos > 0) {
            el.currentTime = pos
            toast(`已恢复到 ${fmtClock(pos)}`, 'info')
          }
          void el.play().catch(() => {})
          el.removeEventListener('loadedmetadata', onMeta)
        }
        if (el.readyState >= 1) onMeta()
        else el.addEventListener('loadedmetadata', onMeta)
      }
    }
  },
  { immediate: true },
)

// ---------- 进度保存 ----------
function persistProgress(force = false) {
  const item = cur.value
  if (!item) return
  if (item.src) return // 保险箱等直链来源不写服务端播放进度
  const pos = currentTime.value
  const dur = duration.value || 0
  if (shouldClear(pos, dur)) {
    saveLocalPos(item.path, 0, 0)
    void playbackSet(item.path, 0, dur).catch(() => {})
    return
  }
  if (!force && !shouldSave(pos, dur)) return
  saveLocalPos(item.path, pos, dur)
  void playbackSet(item.path, pos, dur).catch(() => {})
}

function onTimeUpdate() {
  // 音频进度由 audioEngine 内部监听 + audioController 回写,这里只处理视频。
  if (!isVideo.value) return
  const el = videoEl.value
  if (!el) return
  currentTime.value = el.currentTime
  duration.value = el.duration || duration.value
  if (saveTimer === null) {
    saveTimer = window.setTimeout(() => {
      saveTimer = null
      persistProgress()
    }, 10000)
  }
}

// ---------- 控制 ----------
let sleepTicker: number | null = null

function togglePlay() {
  if (!isVideo.value) {
    engine.toggle()
    return
  }
  const el = videoEl.value
  if (!el) return
  if (el.paused) void el.play()
  else el.pause()
}
function seekBy(sec: number) {
  if (!isVideo.value) {
    engine.seek(engine.currentTime.value + sec)
    return
  }
  const el = videoEl.value
  if (!el) return
  el.currentTime = Math.max(0, Math.min(el.duration || Infinity, el.currentTime + sec))
}
function onSeek(e: Event) {
  const v = Number((e.target as HTMLInputElement).value)
  if (!isVideo.value) {
    engine.seek(v)
    return
  }
  const el = videoEl.value
  if (!el) return
  el.currentTime = v
}
function setRate(value: number) {
  rate.value = clampRate(value)
  if (videoEl.value) videoEl.value.playbackRate = rate.value
  else engine.setRate(rate.value)
}
function onVolume(e: Event) {
  const v = Number((e.target as HTMLInputElement).value)
  volume.value = v
  if (isVideo.value) {
    if (videoEl.value) videoEl.value.volume = v
  } else {
    engine.setVolume(v)
  }
}
function toggleMute() {
  muted.value = !muted.value
  if (isVideo.value) {
    if (videoEl.value) videoEl.value.muted = muted.value
  } else {
    engine.setMuted(muted.value)
  }
}
async function togglePip() {
  const el = videoEl.value
  if (!el || !document.pictureInPictureEnabled) {
    toast('当前浏览器不支持画中画', 'err')
    return
  }
  try {
    if (document.pictureInPictureElement) await document.exitPictureInPicture()
    else await el.requestPictureInPicture()
  } catch {
    toast('画中画启动失败', 'err')
  }
}
function toggleFullscreen() {
  const host = isVideo.value ? videoEl.value?.parentElement ?? null : stageEl.value
  if (!host) return
  if (document.fullscreenElement) void document.exitFullscreen()
  else void host.requestFullscreen().catch(() => {})
}
function onNext(): boolean {
  return player.next()
}
function onPrev(): boolean {
  return player.prev()
}
function close() {
  persistProgress(true)
  player.close()
}
function onEnded() {
  // 音频结束由 audioEngine 的 endedHook(audioController)统一处理,这里只处理视频。
  if (!isVideo.value) return
  persistProgress(true)
  const r = player.advance()
  if (r === 'replay') {
    const el = videoEl.value
    if (el) {
      el.currentTime = 0
      void el.play()
    }
  } else if (r === 'stop') {
    player.close()
  }
  // 'next':index 已变化,watch 会自动换源
}
function pickTrack(i: number) {
  activeTrack.value = i
  const el = videoEl.value
  if (!el) return
  Array.from(el.textTracks).forEach((tt, idx) => {
    tt.mode = idx === i ? 'showing' : 'disabled'
  })
}

/** 字幕循环:关 → 第 1 条 → 第 2 条 → … → 关 */
function cycleTrack() {
  if (tracks.value.length === 0) return
  const next = activeTrack.value + 1
  if (next >= tracks.value.length) {
    activeTrack.value = -1
    pickTrack(-1)
    toast('字幕已关闭', 'info')
  } else {
    activeTrack.value = next
    pickTrack(next)
    toast(`字幕:${tracks.value[next].label}`, 'ok')
  }
}

// 键盘快捷键
function onKey(e: KeyboardEvent) {
  if (!player.open) return
  const target = e.target as HTMLElement
  if (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA') return
  switch (e.key) {
    case ' ':
      e.preventDefault()
      togglePlay()
      break
    case 'ArrowLeft':
      e.preventDefault()
      seekBy(-10)
      break
    case 'ArrowRight':
      e.preventDefault()
      seekBy(10)
      break
    case 'ArrowUp':
      e.preventDefault()
      setVolumeTo(volume.value + 0.1)
      break
    case 'ArrowDown':
      e.preventDefault()
      setVolumeTo(volume.value - 0.1)
      break
    case 'm':
    case 'M':
      toggleMute()
      break
    case 'j':
    case 'J':
      e.preventDefault()
      seekBy(-10)
      break
    case 'l':
    case 'L':
      e.preventDefault()
      seekBy(10)
      break
    case 'k':
    case 'K':
      e.preventDefault()
      togglePlay()
      break
    case 'f':
    case 'F':
      e.preventDefault()
      void toggleFullscreen()
      break
    case 'b':
    case 'B':
      cycleTrack()
      break
    case '[':
      // R21:在 SPEEDS 预设内步进,边界夹取;不再产出 0.5/1.75 等菜单外值。
      setRate(stepRate(rate.value, -1))
      break
    case ']':
      setRate(stepRate(rate.value, 1))
      break
    case 'n':
    case 'N':
      if (!onNext()) toast('已经是最后一个了', 'info')
      break
    case 'p':
    case 'P':
      if (!onPrev()) toast('已经是第一个了', 'info')
      break
    case 'Escape':
      close()
      break
  }
}
function setVolumeTo(v: number) {
  v = Math.max(0, Math.min(1, v))
  volume.value = v
  muted.value = v === 0
  if (isVideo.value) {
    if (videoEl.value) {
      videoEl.value.volume = v
      videoEl.value.muted = muted.value
    }
  } else {
    engine.setVolume(v)
    engine.setMuted(muted.value)
  }
}

// 迷你播放器命令:toggleTick 变化时切换播放状态
watch(
  () => player.toggleTick,
  () => togglePlay(),
)
function bumpPlaying() {
  player.playingTick++
}

/** 视口变化后重新夹取浮窗,避免窗口被拖到可视区外。 */
function onWinResize() {
  if (player.floating) player.setFloatRect({})
}

onMounted(() => {
  window.addEventListener('keydown', onKey)
  window.addEventListener('resize', onWinResize)
  // 睡眠定时检查(音乐页设置 player.sleepAt)
  sleepTicker = window.setInterval(() => {
    if (isVideo.value && player.sleepAt > 0 && Date.now() >= player.sleepAt) {
      player.sleepAt = 0
      videoEl.value?.pause()
      toast('睡眠时间到,已暂停播放', 'info')
    }
    // 音频的睡眠定时由 audioController 统一处理。
  }, 1000)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('resize', onWinResize)
  if (saveTimer !== null) window.clearTimeout(saveTimer)
  if (sleepTicker !== null) window.clearInterval(sleepTicker)
  stopFloatListeners()
})
</script>
<template>
  <Teleport to="body">
    <Transition name="pl">
      <div v-show="player.open && !player.minimized" class="pl__wrap" :class="{ 'pl__wrap--float': player.floating }" :style="floatStyle" @click="rateOpen = false">
        <header class="pl__top" :class="{ 'pl__top--drag': player.floating }" @pointerdown="onDragStart">
          <LnIcon :name="isVideo ? 'video' : 'music'" :size="16" />
          <span class="pl__title" :title="cur?.name">{{ cur?.name }}</span>
          <span v-if="curDir && curDir !== '/'" class="pl__dir" :title="curDir">{{ curDir }}</span>
          <span class="pl__count">{{ player.index + 1 }}/{{ player.list.length }}</span>
          <button class="pl__btn" type="button" :title="loopLabel" @click="cycleLoop">
            <LnIcon :name="loopIcon" :size="18" />
          </button>
          <button class="pl__btn" type="button" title="最小化到迷你播放器" @click="player.minimize()">
            <LnIcon name="chevron-right" :size="18" />
          </button>
          <button class="pl__btn" type="button" title="上一个 (P)" :disabled="!player.hasPrev" @click="onPrev">
            <LnIcon name="prev" :size="17" />
          </button>
          <button class="pl__btn" type="button" title="下一个 (N)" :disabled="!player.hasNext" @click="onNext">
            <LnIcon name="next" :size="17" />
          </button>
          <button class="pl__btn pl__btn--close" type="button" title="关闭 (Esc)" @click="close">
            <LnIcon name="x" :size="18" />
          </button>
        </header>

        <div ref="stageEl" class="pl__stage" :class="{ 'pl__stage--audio': !isVideo }">
          <!-- 音频形态 -->
          <div v-if="!isVideo" class="pl__audio">
            <div class="pl__disc" :class="{ 'pl__disc--spin': playing }">
              <LnIcon name="music" :size="52" />
            </div>
            <p class="pl__audio-name">{{ cur?.name }}</p>
          </div>

          <video
            v-if="isVideo"
            ref="videoEl"
            class="pl__video"
            :src="src"
            autoplay
            playsinline
            @play="playing = true; bumpPlaying()"
            @pause="playing = false; bumpPlaying()"
            @timeupdate="onTimeUpdate"
            @ended="onEnded"
            @click="togglePlay"
            @dblclick="onVideoDblClick"
          >
            <track
              v-for="(t, i) in tracks"
              :key="t.url"
              kind="subtitles"
              :label="t.label"
              :srclang="t.lang || 'zh'"
              :src="withToken(t.url)"
              :default="i === activeTrack"
            >
          </video>
          <!-- 音频由 audioEngine 单例承载(音乐页内嵌卡 + 迷你播放器共用),全屏弹窗不再持有 <audio>。 -->
        </div>

        <footer class="pl__bar">
          <button class="pl__btn" type="button" title="播放/暂停 (空格)" @click="togglePlay">
            <LnIcon :name="playing ? 'pause' : 'play'" :size="18" />
          </button>
          <span class="pl__time">{{ fmtClock(currentTime) }}</span>
          <input
            class="pl__seek"
            type="range"
            min="0"
            :max="duration || 0"
            step="0.5"
            :value="currentTime"
            @input="onSeek"
          >
          <span class="pl__time">{{ fmtClock(duration) }}</span>
          <button class="pl__btn" type="button" :title="muted ? '取消静音 (M)' : '静音 (M)'" @click="toggleMute">
            <LnIcon :name="muted || volume === 0 ? 'volume-off' : 'volume'" :size="16" />
          </button>
          <input class="pl__vol" type="range" min="0" max="1" step="0.05" :value="muted ? 0 : volume" @input="onVolume">

          <template v-if="isVideo">
            <button v-if="player.list.length > 1" class="pl__btn pl__btn--eps" type="button" title="播放列表" @click.stop="epOpen = !epOpen">
              <LnIcon name="list" :size="16" />
              <span class="pl__ep-btn-label">选集</span>
            </button>
            <button v-if="tracks.length > 0" class="pl__btn" type="button" title="切换字幕" @click="cycleTrack">
              <LnIcon name="info" :size="16" />
            </button>
            <button class="pl__btn" type="button" title="倍速" @click.stop="rateOpen = !rateOpen">
              <span class="pl__rate-label">{{ rate }}×</span>
            </button>
            <button class="pl__btn pl__btn--eps" type="button" :title="player.floating ? '返回全屏' : '浮窗模式(可拖动 / 缩放)'" @click="player.toggleFloating()">
              <LnIcon :name="player.floating ? 'maximize' : 'minimize'" :size="15" />
              <span class="pl__ep-btn-label">{{ player.floating ? '全屏' : '浮窗' }}</span>
            </button>
            <button class="pl__btn" type="button" title="浏览器画中画" @click="togglePip">
              <LnIcon name="pip" :size="16" />
            </button>
            <button class="pl__btn" type="button" title="全屏" @click="toggleFullscreen">
              <LnIcon name="maximize" :size="16" />
            </button>
          </template>
        </footer>

        <!-- 浮窗缩放手柄 -->
        <div v-if="player.floating" class="pl__resize" @pointerdown="onResizeStart"></div>

        <!-- 播放列表抽屉:列出当前播放范围(文件夹 / 媒体库)内其余条目,点击即切换 -->
        <aside v-if="epOpen && isVideo" class="pl__ep" @click.stop>
          <header class="pl__ep-head">
            <span>播放列表</span>
            <span class="pl__ep-count">{{ player.index + 1 }} / {{ player.list.length }}</span>
            <button class="pl__btn" type="button" title="关闭选集" @click="epOpen = false">
              <LnIcon name="x" :size="16" />
            </button>
          </header>
          <div class="pl__ep-list">
            <button
              v-for="(it, i) in player.list"
              :key="it.path"
              class="pl__ep-item"
              :class="{ 'pl__ep-item--on': i === player.index }"
              type="button"
              @click="pickEpisode(i)"
            >
              <span class="pl__ep-thumb">
                <img decoding="async" v-if="!epThumbFailed.has(it.path)" :src="it.thumb ?? thumbUrl(it.path, 160)" loading="lazy" alt="" @error="epThumbFailed.add(it.path)">
                <LnIcon v-else name="video" :size="18" />
                <span v-if="i === player.index" class="pl__ep-playing"><LnIcon name="play" :size="14" /></span>
              </span>
              <span class="pl__ep-name" :title="it.name">{{ it.name }}</span>
            </button>
          </div>
        </aside>

        <!-- 倍速菜单 -->
        <div v-if="rateOpen" class="pl__rate" @click.stop>
          <button
            v-for="s in SPEEDS"
            :key="s"
            class="pl__rate-item"
            :class="{ 'pl__rate-item--on': rate === s }"
            type="button"
            @click="setRate(s); rateOpen = false"
          >
            {{ s }}×
          </button>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.pl__wrap {
  position: fixed;
  inset: 0;
  z-index: 1300;
  display: flex;
  flex-direction: column;
  background: #000;
  color: #eee;
}
.pl__top {
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-3) var(--sp-4);
  background: linear-gradient(rgba(0, 0, 0, 0.7), transparent);
}
.pl__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.pl__count { font-size: var(--fs-xs); color: #aaa; flex: none; }
.pl__dir {
  max-width: 32vw;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-xs);
  color: #9aa4b2;
}
.pl__btn {
  width: 36px;
  height: 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: #ddd;
}
.pl__btn:hover { background: rgba(255, 255, 255, 0.14); color: #fff; }
.pl__btn:disabled { opacity: 0.35; }
.pl__btn--close { margin-left: var(--sp-2); }

.pl__stage {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 0;
}
.pl__video {
  width: 100%;
  height: 100%;
  object-fit: contain;
  outline: none;
}
.pl__stage--audio { background: radial-gradient(ellipse at center, #14181f 0%, #000 75%); }
.pl__audio {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-4);
}
.pl__disc {
  width: 160px;
  height: 160px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, #1c222c, #0b0d11);
  border: 3px solid #2a323e;
  color: #6ea8fe;
}
.pl__disc--spin { animation: pl-spin 8s linear infinite; }
@keyframes pl-spin {
  to { transform: rotate(360deg); }
}
.pl__audio-name {
  font-size: var(--fs-lg);
  max-width: 70vw;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pl__bar {
  position: absolute;
  bottom: 0;
  left: 0;
  right: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-4) var(--sp-3);
  background: linear-gradient(transparent, rgba(0, 0, 0, 0.75));
}
.pl__time {
  font-size: var(--fs-xs);
  color: #bbb;
  flex: none;
  min-width: 44px;
  text-align: center;
  font-variant-numeric: tabular-nums;
}
.pl__seek {
  flex: 1;
  min-width: 0;
  height: 4px;
  accent-color: #6ea8fe;
  cursor: pointer;
}
.pl__vol { width: 84px; height: 4px; accent-color: #6ea8fe; cursor: pointer; flex: none; }
.pl__rate-label { font-size: var(--fs-xs); font-weight: 700; }
.pl__btn--eps { width: auto; padding: 0 var(--sp-2); gap: 4px; }
.pl__ep-btn-label { font-size: var(--fs-xs); }

/* 选集抽屉 */
.pl__ep {
  position: absolute;
  top: 58px;
  right: var(--sp-4);
  bottom: 64px;
  z-index: 20;
  width: min(360px, 88vw);
  display: flex;
  flex-direction: column;
  background: rgba(14, 17, 22, 0.97);
  border: 1px solid #2a323e;
  border-radius: var(--radius-lg);
  overflow: hidden;
  /* R07:扁平无阴影,靠 border 区分浮层边界(六主题 token 一致)。 */
}
.pl__ep-head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border-bottom: 1px solid #2a323e;
  font-size: var(--fs-md);
  font-weight: 600;
}
.pl__ep-count { margin-left: auto; font-size: var(--fs-xs); color: #9aa4b2; }
.pl__ep-list { flex: 1; min-height: 0; overflow-y: auto; padding: var(--sp-1); }
.pl__ep-item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  padding: var(--sp-1);
  border-radius: var(--radius-md);
  color: #d8dde6;
  text-align: left;
}
.pl__ep-item:hover { background: rgba(255, 255, 255, 0.08); }
.pl__ep-item--on { background: rgba(110, 168, 254, 0.16); color: #fff; }
.pl__ep-thumb {
  position: relative;
  width: 68px;
  height: 40px;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  background: #1c222c;
  overflow: hidden;
  color: #8b95a5;
}
.pl__ep-thumb img { width: 100%; height: 100%; object-fit: cover; }
.pl__ep-playing {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.45);
  color: #fff;
}
.pl__ep-name {
  flex: 1;
  min-width: 0;
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pl__rate {
  position: absolute;
  right: var(--sp-4);
  bottom: 56px;
  z-index: 12;
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: var(--sp-1);
  background: rgba(20, 24, 31, 0.96);
  border: 1px solid #2a323e;
  border-radius: var(--radius-md);
}
.pl__rate-item {
  min-width: 84px;
  min-height: 34px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  color: #ddd;
  font-size: var(--fs-sm);
  text-align: left;
}
.pl__rate-item:hover { background: rgba(255, 255, 255, 0.12); }
.pl__rate-item--on { color: #6ea8fe; }

/* 浮窗模式:可拖动 / 缩放的小窗 */
.pl__wrap--float {
  /* 不能用 inset:auto !important:会连内联的 left/top 一起覆盖,
     窗口退回文档流静态位置(常在可视区之外),表现为「浮窗看不见」。 */
  inset: auto;
  right: auto;
  bottom: auto;
  border-radius: var(--radius-lg);
  /* 原 box-shadow 兼具 1px 边框作用:改用 outline 保留边界,零阴影。 */
  outline: 1px solid var(--l-outline);
  outline-offset: -1px;
  overflow: hidden;
}
.pl__wrap--float .pl__top {
  position: static;
  background: rgba(0, 0, 0, 0.65);
  padding: var(--sp-2) var(--sp-3);
}
.pl__top--drag { cursor: move; }
.pl__wrap--float .pl__bar {
  position: static;
  background: rgba(0, 0, 0, 0.65);
  padding: var(--sp-2);
}
.pl__wrap--float .pl__stage { background: #000; }
.pl__resize {
  position: absolute;
  right: 0;
  bottom: 0;
  width: 18px;
  height: 18px;
  z-index: 15;
  cursor: nwse-resize;
  background: linear-gradient(135deg, transparent 50%, rgba(255, 255, 255, 0.45) 50%);
}

.pl-enter-active, .pl-leave-active { transition: opacity var(--dur) var(--ease); }
.pl-enter-from, .pl-leave-to { opacity: 0; }
</style>
