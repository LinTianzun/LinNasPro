<script setup lang="ts">
// 音乐页(对齐原版):左播放器卡 + 右播放列表卡双栏(≤720px 单列)。
// 音频引擎为 audioEngine 单例,控制与状态同源;三态循环 / 睡眠定时 / 续播沿用。
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { mediaList, type IndexHit } from '@/api/modules/media'
import { thumbUrl } from '@/api/modules/files'
import { useAppStore } from '@/stores/app'
import { usePlayerStore, type LoopMode } from '@/stores/player'
import { useMusicStore } from '@/stores/music'
import { toast } from '@/stores/toast'
import { fmtSize, fmtTime } from '@/lib/format'
import { createTicker } from '@/lib/ticker'
import * as engine from '@/lib/audioEngine'
import { askConfirm } from '@/lib/confirm'

const props = withDefaults(
  defineProps<{
    /** 嵌入到媒体库里时隐藏页头,并改用 props 而不是路由参数。 */
    embedded?: boolean
    initLib?: string
    initPath?: string
  }>(),
  { embedded: false, initLib: '', initPath: '' },
)

const app = useAppStore()
const player = usePlayerStore()
const music = useMusicStore()
const route = useRoute()

// ---- 当前曲目封面:优先同目录的 cover/folder/front/album 图,找不到就回退黑胶 ----
const coverUrl = ref('')
const coverCache = new Map<string, string>()
let coverSeq = 0
function libOfPath(path: string): string {
  const m = /^\/([^/]+)\//.exec(path)
  return m ? m[1] : ''
}
async function loadCover(path: string): Promise<void> {
  const seq = ++coverSeq
  coverUrl.value = ''
  if (!path.startsWith('/')) return
  const cut = path.lastIndexOf('/')
  const dir = cut > 0 ? path.slice(0, cut) : ''
  if (coverCache.has(dir)) {
    coverUrl.value = coverCache.get(dir) ?? ''
    return
  }
  try {
    const list = await mediaList('image', { lib: libOfPath(path), prefix: dir ? `${dir}/` : undefined, limit: 60 })
    const named = list.find((x) => /^(cover|folder|front|album|poster|artwork)\.(jpe?g|png|webp|avif)$/i.test(x.name))
    const pick = named ?? list[0]
    const url = pick ? thumbUrl(pick.path, 380) : ''
    coverCache.set(dir, url)
    if (seq === coverSeq) coverUrl.value = url
  } catch {
    if (seq === coverSeq) coverUrl.value = ''
  }
}
watch(
  () => player.current?.path ?? '',
  (p) => void loadCover(p),
  { immediate: true },
)

const lib = ref('')
const filter = ref('')
const hits = ref<IndexHit[]>([])
const loading = ref(false)
const error = ref('')
const sleepOpen = ref(false)
const customSleepOpen = ref(false)
const customSleepMin = ref(30)
/** 当前选中的自定义歌单(id);空 = 全部 / 收藏 */
const activePl = ref('')
const plNewOpen = ref(false)
const plNewName = ref('')
/** 「加入歌单」选择弹窗:先选目标歌单,避免默认塞进第一个歌单。 */
const plPickOpen = ref(false)
const plPickTrack = ref<{ path: string; name: string } | null>(null)
const plPickName = ref('')

// R23:三态 emoji(⥁/⥂/⤨)改用批 1 已在 lib/icons.ts 注册的 SVG 名,
// 与 PlayerModal 顶栏循环按钮同一套图标;切换顺序 / label / toast 文案全部保持不变。
const LOOP_UI: { key: LoopMode; icon: string; label: string; next: string }[] = [
  { key: 'list', icon: 'repeat', label: '列表播放', next: '单曲循环' },
  { key: 'one', icon: 'repeat-1', label: '单曲循环', next: '随机播放' },
  { key: 'random', icon: 'shuffle', label: '随机播放', next: '列表播放' },
]

async function load() {
  loading.value = true
  error.value = ''
  try {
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
let startHandled = false
/** 进入页面时的定位曲目:只高亮不自动播放(用户明确要求进入不发声)。 */
const previewPath = ref('')
async function startFrom(want: string) {
  if (!want || startHandled) return
  const idx = shown.value.findIndex((h) => h.path === want)
  if (idx >= 0) {
    startHandled = true
    previewPath.value = want
    void nextTick(() => {
      listRef.value
        ?.querySelector<HTMLElement>(`[data-track="${idx}"]`)
        ?.scrollIntoView({ block: 'nearest' })
    })
  }
}
onMounted(async () => {
  if (props.embedded) {
    if (props.initLib) lib.value = props.initLib
    await load()
    await startFrom(props.initPath)
    return
  }
  const qLib = typeof route.query.lib === 'string' ? route.query.lib : ''
  if (qLib) lib.value = qLib
  await load()
  await startFrom(typeof route.query.path === 'string' ? route.query.path : '')
})
watch(
  () => props.initPath,
  (p) => {
    if (props.embedded) void startFrom(p)
  },
)

const shown = computed(() => {
  let list = hits.value
  if (activePl.value) {
    const p = music.playlists.find((x) => x.id === activePl.value)
    const byPath = new Map(hits.value.map((h) => [h.path, h]))
    list = (p?.paths ?? []).map((pp) => byPath.get(pp)).filter((x): x is IndexHit => !!x)
  } else if (music.favOnly) {
    list = list.filter((h) => music.isFav(h.path))
  }
  const kw = filter.value.trim().toLowerCase()
  if (kw) list = list.filter((h) => h.name.toLowerCase().includes(kw))
  return list
})

const activePlaylist = computed(() => music.playlists.find((p) => p.id === activePl.value) ?? null)

function selectPl(id: string) {
  activePl.value = id
  if (id) music.favOnly = false
}
function createPl() {
  const p = music.createPlaylist(plNewName.value)
  if (!p) return
  plNewName.value = ''
  plNewOpen.value = false
  activePl.value = p.id
  music.favOnly = false
  toast(`已创建歌单「${p.name}」`, 'ok')
}
async function deleteActivePl() {
  if (!activePl.value) return
  const p = activePlaylist.value
  if (!p) return
  if (!await askConfirm(`删除歌单「${p.name}」?(不会删除文件)`)) return
  music.deletePlaylist(p.id)
  activePl.value = ''
  toast('歌单已删除', 'ok')
}
/** 把曲目加入当前歌单;没有选中歌单时自动建一个「我的歌单」。 */
function addToPlaylist(h: { path: string; name: string }) {
  let id = activePl.value
  if (!id) {
    const p = music.playlists[0] ?? music.createPlaylist('我的歌单')
    if (!p) return
    id = p.id
  }
  const added = music.addToPlaylist(id, h.path)
  const name = music.playlists.find((p) => p.id === id)?.name ?? '歌单'
  toast(added ? `已加入「${name}」` : `「${name}」中已有这首歌`, added ? 'ok' : 'info')
}
/** 打开歌单选择器:让用户自己挑目标歌单,或当场新建。 */
function openPlPick(h: { path: string; name: string }) {
  plPickTrack.value = h
  plPickName.value = ''
  plPickOpen.value = true
}
function pickPlaylist(id: string) {
  const h = plPickTrack.value
  if (!h) return
  const added = music.addToPlaylist(id, h.path)
  const name = music.playlists.find((p) => p.id === id)?.name ?? '歌单'
  toast(added ? `已加入「${name}」` : `「${name}」中已有这首歌`, added ? 'ok' : 'info')
  plPickOpen.value = false
}
function pickNewPlaylist() {
  const h = plPickTrack.value
  const p = music.createPlaylist(plPickName.value)
  if (!h || !p) return
  music.addToPlaylist(p.id, h.path)
  toast(`已创建「${p.name}」并加入`, 'ok')
  plPickOpen.value = false
}
function addCurrent() {
  const p = player.current
  if (!p) {
    toast('还没有在播放的曲目', 'info')
    return
  }
  addToPlaylist(p)
}
function removeFromPl(h: { path: string }) {
  if (!activePl.value) return
  music.removeFromPlaylist(activePl.value, h.path)
}

/** 播放列表中点击:整列表作为播放序列,音频不弹全屏 modal(由引擎 + 内嵌卡接管)。 */
function playAt(i: number) {
  const list = shown.value.map((h) => ({ path: h.path, name: h.name }))
  if (list.length === 0) {
    toast('没有可播放的曲目', 'info')
    return
  }
  previewPath.value = ''
  player.loop = music.loop
  player.play(list, i, 'audio')
}

function playAll() {
  playAt(0)
}
function nextTrack() {
  const r = player.advance()
  if (r === 'replay') {
    engine.seek(0)
    void engine.play()
  } else if (r === 'stop') {
    engine.pause()
    player.close()
  }
}
function prevTrack() {
  if (!player.prev()) engine.seek(0)
}
function cycleLoop() {
  const order: LoopMode[] = ['list', 'one', 'random']
  const next = order[(order.indexOf(music.loop) + 1) % order.length]
  music.setLoop(next)
  player.loop = next
  toast(`已切换:${LOOP_UI.find((m) => m.key === next)?.label}`, 'info')
}

/** 睡眠定时:0 关闭;其它分钟数到点暂停(控制器与 PlayerModal 都会检查)。 */
function toggleSleep(minutes: number) {
  if (minutes <= 0) {
    player.sleepAt = 0
    toast('已关闭睡眠定时', 'info')
  } else {
    player.sleepAt = Date.now() + minutes * 60000
    toast(`将在 ${minutes} 分钟后暂停`, 'ok')
  }
  sleepOpen.value = false
  customSleepOpen.value = false
}
function applyCustomSleep() {
  const m = Math.max(1, Math.min(600, Math.round(Number(customSleepMin.value) || 1)))
  toggleSleep(m)
}

const sleepRemainTick = ref(0)
// 睡眠定时倒计时:只在定时生效期间跑,并在卸载时停掉。
// 早先在 setup 顶层裸调 setInterval 且从不清理,每进一次音乐页就会多挂一个秒级定时器。
const sleepTicker = createTicker(() => {
  sleepRemainTick.value++
})
watch(
  () => player.sleepAt,
  (at) => {
    if (at > 0) sleepTicker.start()
    else sleepTicker.stop()
  },
  { immediate: true },
)
onUnmounted(() => sleepTicker.stop())
const sleepRemain = computed(() => {
  void sleepRemainTick.value
  if (player.sleepAt <= 0) return ''
  const s = Math.max(0, Math.floor((player.sleepAt - Date.now()) / 1000))
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`
})

function fmtClock(s: number): string {
  if (!Number.isFinite(s) || s < 0) return '0:00'
  const h = Math.floor(s / 3600)
  const m = Math.floor((s % 3600) / 60)
  const sec = Math.floor(s % 60)
  return h > 0 ? `${h}:${String(m).padStart(2, '0')}:${String(sec).padStart(2, '0')}` : `${m}:${String(sec).padStart(2, '0')}`
}
function onSeek(e: Event) {
  engine.seek(Number((e.target as HTMLInputElement).value))
}
function onVolume(e: Event) {
  engine.setVolume(Number((e.target as HTMLInputElement).value))
}

/** 当前曲目在列表中的位置(用于高亮与滚动)。 */
const currentPath = computed(() => player.mode === 'audio' ? player.current?.path ?? '' : '')
const playingIndex = computed(() => shown.value.findIndex((h) => h.path === currentPath.value))
const listRef = ref<HTMLElement | null>(null)
watch(playingIndex, async (idx) => {
  if (idx < 0) return
  await nextTick()
  const row = listRef.value?.querySelector(`[data-track="${idx}"]`)
  row?.scrollIntoView({ block: 'nearest', behavior: 'smooth' })
})

const libName = (id: string) => app.libs.find((l) => l.id === id)?.name ?? id
const libOptions = computed(() => [
  { value: '', label: '全部存储库' },
  ...app.enabledLibs.map((l) => ({ value: l.id, label: l.name })),
])
const extOf = (name: string) => (name.lastIndexOf('.') > 0 ? name.slice(name.lastIndexOf('.') + 1).toUpperCase() : '—')
const titleOf = (name: string) => (name.lastIndexOf('.') > 0 ? name.slice(0, name.lastIndexOf('.')) : name)
const artistOf = (path: string) => {
  const parent = path.slice(0, path.lastIndexOf('/'))
  return parent.slice(parent.lastIndexOf('/') + 1) || libName(path.split('/')[1] ?? '')
}
const loopMeta = computed(() => LOOP_UI.find((m) => m.key === music.loop) ?? LOOP_UI[0])
const volPct = computed(() => Math.round((engine.muted.value ? 0 : engine.volume.value) * 100))
const currentExt = computed(() => (player.current ? extOf(player.current.name) : ''))
const currentSize = computed(() => {
  const p = player.current?.path
  if (!p) return 0
  return hits.value.find((h) => h.path === p)?.size ?? 0
})
</script>

<template>
  <div class="music" :class="{ 'music--embedded': embedded }">
    <header v-if="!embedded" class="music-head">
      <div class="music-head__txt">
        <h1 class="music-head__title">音乐</h1>
        <p class="music-head__sub">{{ hits.length }} 首曲目 · {{ activePlaylist ? activePlaylist.name : music.favOnly ? '收藏' : '全部存储库' }}</p>
      </div>
      <div class="music-head__ops">
        <LnBtn variant="ghost" size="sm" icon="refresh" data-testid="music-refresh" @click="load()">刷新</LnBtn>
        <LnBtn variant="primary" size="sm" icon="play" :disabled="!shown.length" @click="playAll">播放全部</LnBtn>
      </div>
    </header>
    <div class="music-hero">
      <!-- 左:播放器卡 -->
      <LnCard class="player-card">
        <div class="player-card__glow" aria-hidden="true" />
        <div v-if="sleepRemain" class="player-card__sleep-badge" title="睡眠定时剩余">🌙 {{ sleepRemain }}</div>

        <div class="player-card__stage">
          <div class="player-card__disc" :class="{ 'player-card__disc--spin': engine.playing.value }">
            <img
              v-if="coverUrl"
              class="player-card__cover"
              data-testid="music-cover"
              :src="coverUrl"
              alt=""
              decoding="async"
              @error="coverUrl = ''" loading="lazy"
            />
            <span v-for="n in 4" :key="n" class="player-card__groove" :style="{ inset: `${n * 12}px` }" />
            <div v-if="!coverUrl" class="player-card__label">
              <LnIcon name="music" :size="30" />
            </div>
          </div>
        </div>

        <div class="player-card__track">
          <span class="player-card__name" :title="player.current?.name">{{ player.current ? titleOf(player.current.name) : '未选择歌曲' }}</span>
          <span class="player-card__artist">{{ player.current ? artistOf(player.current.path) : '在右侧列表中选择一首开始播放' }}</span>
          <div class="player-card__tags">
            <span v-if="currentExt" class="player-card__tag">{{ currentExt }}</span>
            <span v-if="currentSize" class="player-card__tag">{{ fmtSize(currentSize) }}</span>
            <LnBtn v-if="player.current" variant="ghost" size="sm" @click="addCurrent">＋ 加入歌单</LnBtn>
          </div>
        </div>

        <div class="player-card__eq" :class="{ 'player-card__eq--on': engine.playing.value }">
          <i v-for="n in 14" :key="n" :style="{ animationDelay: `${n * 0.07}s` }" />
        </div>

        <div class="player-card__progress">
          <span class="player-card__time">{{ fmtClock(engine.currentTime.value) }}</span>
          <input class="player-card__seek" type="range" min="0" :max="engine.duration.value || 0" step="0.5"
            :value="engine.currentTime.value" @input="onSeek">
          <span class="player-card__time">{{ fmtClock(engine.duration.value) }}</span>
        </div>

        <div class="player-card__controls">
          <button class="player-card__ctl" type="button" data-testid="music-loop" :title="`${loopMeta.label} (点击切换${loopMeta.next})`" @click="cycleLoop">
            <LnIcon class="player-card__loop" :name="loopMeta.icon" :size="22" />
          </button>
          <button class="player-card__ctl" type="button" title="上一首" @click="prevTrack">
            <LnIcon name="prev" :size="22" />
          </button>
          <button class="player-card__ctl player-card__ctl--main" type="button" :title="engine.playing.value ? '暂停' : '播放'" @click="engine.toggle()">
            <LnIcon :name="engine.playing.value ? 'pause' : 'play'" :size="30" />
          </button>
          <button class="player-card__ctl" type="button" title="下一首" @click="nextTrack">
            <LnIcon name="next" :size="22" />
          </button>
          <div class="player-card__sleep-wrap">
            <button class="player-card__ctl" type="button" title="睡眠定时" @click="sleepOpen = !sleepOpen">
              <LnIcon name="moon" :size="20" />
            </button>
            <div v-if="sleepOpen" class="player-card__sleep">
              <LnBtn variant="ghost" size="sm" @click="toggleSleep(0)">关闭定时</LnBtn>
              <LnBtn v-for="m in [15, 30, 45, 60]" :key="m" variant="ghost" size="sm" @click="toggleSleep(m)">{{ m }} 分钟</LnBtn>
              <LnBtn variant="ghost" size="sm" @click="customSleepOpen = !customSleepOpen">自定义 1–600 分钟…</LnBtn>
              <div v-if="customSleepOpen" class="player-card__sleep-custom">
                <input v-model.number="customSleepMin" type="number" min="1" max="600">
                <LnBtn size="sm" @click="applyCustomSleep">确定</LnBtn>
              </div>
            </div>
          </div>
        </div>

        <div class="player-card__volume">
          <button class="player-card__ctl" type="button" :title="engine.muted.value ? '取消静音' : '静音'" @click="engine.toggleMute()">
            <LnIcon :name="engine.muted.value || engine.volume.value === 0 ? 'volume-off' : 'volume'" :size="18" />
          </button>
          <input class="player-card__vol" type="range" min="0" max="1" step="0.05" :value="engine.muted.value ? 0 : engine.volume.value" @input="onVolume">
          <span class="player-card__vol-pct">{{ volPct }}%</span>
        </div>
      </LnCard>

      <!-- 右:播放列表卡 -->
      <LnCard class="playlist-card">
        <div class="playlist-card__head">
          <h3 class="playlist-card__title">{{ activePlaylist ? activePlaylist.name : '播放列表' }} <span>{{ shown.length }} 首</span></h3>
          <div class="playlist-card__tools">
            <LnInput v-model="filter" placeholder="筛选歌名…" class="playlist-card__filter" />
            <LnSelect v-model="lib" class="playlist-card__lib" :options="libOptions" title="按存储库筛选" @change="load()" />
          </div>
        </div>
        <div class="playlist-card__chips">
          <LnChip :active="!activePl && !music.favOnly" clickable @click="activePl = ''; music.favOnly = false">全部</LnChip>
          <LnChip :active="!activePl && music.favOnly" clickable @click="activePl = ''; music.favOnly = !music.favOnly">♥ 收藏{{ music.favOnly ? '' : `(${music.favs.size})` }}</LnChip>
          <LnChip v-for="p in music.playlists" :key="p.id" :active="activePl === p.id" clickable @click="selectPl(p.id)">
            ♪ {{ p.name }} ({{ p.paths.length }})
          </LnChip>
          <LnBtn variant="ghost" size="sm" @click="plNewOpen = !plNewOpen">+ 新建歌单</LnBtn>
          <LnBtn v-if="activePlaylist" variant="ghost" size="sm" icon="trash" @click="deleteActivePl">删除歌单</LnBtn>
        </div>
        <div v-if="plNewOpen" class="pl-new-form">
          <input v-model="plNewName" placeholder="歌单名称" maxlength="30" @keyup.enter="createPl">
          <LnBtn variant="primary" size="sm" :disabled="!plNewName.trim()" @click="createPl">创建</LnBtn>
          <LnBtn variant="ghost" size="sm" @click="plNewOpen = false">取消</LnBtn>
        </div>

        <!-- 首屏 / 整页列表加载失败:整块错误态 + 重试(和「没有数据」的空态区分开) -->
        <LnErrorState
          v-if="error && hits.length === 0"
          title="音乐列表没加载出来"
          :hint="error"
          :busy="loading"
          data-testid="music-error"
          @retry="load()"
        />
        <!-- 已经有数据时刷新失败:保留已渲染的列表,只给一条内联提示 + 重试 -->
        <div v-if="error && hits.length > 0" class="music__inline-error" role="alert" data-testid="music-inline-error">
          <LnIcon name="alert" :size="14" />
          <span>{{ error }}</span>
          <LnBtn size="sm" variant="ghost" data-testid="music-inline-error-retry" @click="load()">重试</LnBtn>
        </div>

        <!-- 列表本体:错误态 / 空态都不整块替换已经渲染出来的内容 -->
        <LnSpinner v-if="!error && loading && hits.length === 0" class="music__loading" />
        <LnEmptyState v-else-if="!error && shown.length === 0" icon="music" :title="music.favOnly ? '还没有收藏的曲目' : '还没有音频文件'" hint="点击曲目行右侧 ♥ 收藏;在文件浏览或媒体库也能播放音频" />

        <div v-else-if="!error || hits.length > 0" ref="listRef" class="playlist-card__list">
          <div
            v-for="(h, i) in shown"
            :key="h.path"
            class="trow"
            :class="{ 'trow--playing': h.path === currentPath || h.path === previewPath }"
            :data-track="i"
            @click="playAt(i)"
          >
            <span class="trow__idx">
              <span v-if="h.path === currentPath" class="trow__bars" aria-label="正在播放"><i /><i /><i /></span>
              <template v-else>{{ i + 1 }}</template>
            </span>
            <span class="trow__name" :title="h.path">{{ titleOf(h.name) }}</span>
            <span class="trow__meta">{{ fmtSize(h.size) }} · {{ fmtTime(h.modTime) }}</span>
            <span class="trow__ext">{{ extOf(h.name) }}</span>
            <button
              v-if="activePl"
              class="trow__fav trow__fav--on"
              type="button"
              title="从歌单移除"
              @click.stop="removeFromPl(h)"
            >×</button>
            <button
              v-else
              class="trow__add"
              type="button"
              title="加入歌单"
              @click.stop="openPlPick(h)"
            >＋</button>
            <button
              class="trow__fav"
              :class="{ 'trow__fav--on': music.isFav(h.path) }"
              type="button"
              :title="music.isFav(h.path) ? '取消收藏' : '收藏'"
              @click.stop="music.toggleFav(h.path)"
            >{{ music.isFav(h.path) ? '♥' : '♡' }}</button>
          </div>
        </div>
      </LnCard>
    </div>

    <!-- 加入歌单:自己挑目标歌单 / 新建 -->
    <LnModal v-model="plPickOpen" title="加入歌单" width="380px">
      <div class="pl-pick">
        <div v-if="plPickTrack" class="pl-pick__song" :title="plPickTrack.name">{{ titleOf(plPickTrack.name) }}</div>
        <div class="pl-pick__new">
          <input v-model="plPickName" class="pl-pick__input" placeholder="新建歌单名称" maxlength="30" @keyup.enter="pickNewPlaylist">
          <LnBtn variant="primary" size="sm" :disabled="!plPickName.trim()" @click="pickNewPlaylist">新建并加入</LnBtn>
        </div>
        <div class="pl-pick__label">选择已有歌单</div>
        <button v-for="p in music.playlists" :key="p.id" class="pl-pick__item" type="button" @click="pickPlaylist(p.id)">
          <LnIcon name="music" :size="15" />
          <span class="pl-pick__name">{{ p.name }}</span>
          <span class="pl-pick__count">{{ p.paths.length }} 首</span>
        </button>
        <LnEmptyState v-if="music.playlists.length === 0" compact icon="music" class="pl-pick__empty" title="还没有歌单" hint="在上方输入名称新建" />
      </div>
    </LnModal>
  </div>
</template>

<style scoped>
.music-head { display: flex; align-items: flex-end; justify-content: space-between; gap: var(--sp-3); margin-bottom: var(--sp-4); }
.music-head__title { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; line-height: 1.2; }
.music-head__sub { margin-top: 4px; font-size: var(--fs-sm); color: var(--l-text-dim); }
.music-head__ops { display: flex; align-items: center; gap: var(--sp-2); flex: none; }
.music-head__ops :deep(.ln-btn) { white-space: nowrap; }
.trow__bars { display: inline-flex; align-items: flex-end; gap: 2px; height: 12px; }
.trow__bars i { width: 2px; height: 5px; border-radius: 1px; background: var(--l-primary); animation: trow-bar .9s ease-in-out infinite alternate; }
.trow__bars i:nth-child(2) { animation-delay: .15s; }
.trow__bars i:nth-child(3) { animation-delay: .3s; }
@keyframes trow-bar { from { height: 3px; } to { height: 12px; } }

.music {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  min-height: calc(100vh - var(--header-h) - var(--sp-6));
  padding-bottom: var(--sp-4);
}
.music-hero { width: 100%; display: grid; grid-template-columns: minmax(340px, 5fr) minmax(380px, 7fr); gap: var(--sp-3); align-items: stretch; }
@media (max-width: 720px) { .music { min-height: 0; } .music-hero { grid-template-columns: 1fr; } }

/* 左:播放器卡 */
.player-card {
  position: relative;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--sp-3);
  padding: var(--sp-6) var(--sp-5);
  border-radius: var(--radius-xl);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: linear-gradient(165deg, color-mix(in srgb, var(--l-primary) 9%, var(--l-surface)), var(--l-surface) 58%);
}
.player-card__glow {
  position: absolute;
  top: -42%;
  left: 50%;
  width: 340px;
  height: 340px;
  transform: translateX(-50%);
  border-radius: 50%;
  background: radial-gradient(circle, rgb(40 91 200 / 0.30), transparent 70%);
  background: var(--l-primary);  background: radial-gradient(circle, color-mix(in srgb, var(--l-primary) 30%, transparent), transparent 70%);
  filter: blur(8px);
  pointer-events: none;
  /* 与媒体库播放卡同款极缓呼吸,三态质感统一;reduced-motion 全局兜底。 */
  animation: glow-breathe 9s var(--ease) infinite alternate;
}
@keyframes glow-breathe {
  from { opacity: 0.55; transform: translateX(-50%) scale(0.92); }
  to { opacity: 1; transform: translateX(-50%) scale(1.08); }
}
.player-card__sleep-badge { position: absolute; top: var(--sp-3); right: var(--sp-3); z-index: 2; font-size: var(--fs-caption); color: var(--l-amber); background: rgb(242 200 121 / 0.12); background: color-mix(in srgb, var(--l-amber) 12%, transparent); padding: 2px 8px; border-radius: var(--radius-pill); }
.player-card__stage { position: relative; z-index: 1; display: grid; place-items: center; }
.player-card__disc {
  position: relative;
  width: 190px;
  height: 190px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: radial-gradient(circle at 50% 38%, #2c2c31, #101014 60%, #050506);
  box-shadow: var(--sh-disc);
}
/* 真实封面贴在黑胶上:留一圈黑边,跟着唱片一起转;找不到封面时仍显示原标签。 */
.player-card__cover {
  position: absolute;
  inset: 9px;
  width: calc(100% - 18px);
  height: calc(100% - 18px);
  border-radius: 50%;
  object-fit: cover;
  background: var(--l-surface);
}
.player-card__groove { position: absolute; border-radius: 50%; border: 1px solid rgb(255 255 255 / 7%); }
.player-card__label {
  position: relative;
  width: 66px;
  height: 66px;
  border-radius: 50%;
  display: grid;
  place-items: center;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 52%, #fff));
  color: var(--l-on-primary);
  box-shadow: var(--sh-glow-spot);
}
.player-card__disc--spin { animation: disc-spin 12s linear infinite; }
@keyframes disc-spin { to { transform: rotate(360deg); } }
.player-card__track { position: relative; z-index: 1; display: flex; flex-direction: column; align-items: center; gap: 4px; max-width: 100%; }
.player-card__name { font-size: var(--fs-title); font-weight: var(--fw-bold); letter-spacing: -0.01em; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 100%; }
.player-card__artist { font-size: var(--fs-sm); color: var(--l-text-dim); letter-spacing: 0.02em; }
.player-card__tags { display: flex; align-items: center; gap: var(--sp-2); margin-top: var(--sp-1); flex-wrap: wrap; justify-content: center; }
.player-card__tag { font-size: var(--fs-xs); color: var(--l-text-dim); padding: 1px 8px; border-radius: var(--radius-pill); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); }
.player-card__add { font-size: var(--fs-caption); color: var(--l-primary); padding: 2px 10px; border-radius: var(--radius-pill); border: var(--stroke) dashed rgb(40 91 200 / 0.45); border: var(--stroke) dashed color-mix(in srgb, var(--l-primary) 45%, transparent); }
.player-card__add:hover { background: rgb(40 91 200 / 0.12); background: color-mix(in srgb, var(--l-primary) 12%, transparent); }
.player-card__eq { position: relative; z-index: 1; display: flex; align-items: flex-end; gap: 3px; height: 22px; }
.player-card__eq i { width: 3px; height: 4px; background: var(--l-primary); border-radius: 2px; opacity: 0.3; }
.player-card__eq--on i { opacity: 1; animation: eq-bounce 0.9s ease-in-out infinite alternate; }
@keyframes eq-bounce { from { height: 4px; } to { height: 20px; } }
.player-card__progress { position: relative; z-index: 1; display: flex; align-items: center; gap: var(--sp-2); width: 100%; }
.player-card__time { font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; min-width: 40px; text-align: center; }
.player-card__seek { flex: 1; height: 5px; accent-color: var(--l-primary); cursor: pointer; }
.player-card__controls { position: relative; z-index: 1; display: flex; align-items: center; gap: var(--sp-4); }
.player-card__ctl { width: 40px; height: 40px; display: inline-flex; align-items: center; justify-content: center; border-radius: 50%; color: var(--l-text-dim); transition: color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease); }
.player-card__ctl:hover { color: var(--l-text); background: var(--l-surface-high); }
.player-card__ctl--main {
  width: 62px;
  height: 62px;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: linear-gradient(145deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 68%, #000));
  color: var(--l-on-primary);
  box-shadow: var(--sh-glow-strong);
}
.player-card__ctl--main:hover { color: var(--l-on-primary); background: var(--l-primary); filter: brightness(1.06); transform: scale(1.03); }
.player-card__loop { display: inline-flex; }
.player-card__sleep-wrap { position: relative; }
.player-card__sleep { position: absolute; bottom: calc(100% + 6px); left: 50%; transform: translateX(-50%); min-width: 140px; padding: var(--sp-1); background: var(--l-surface); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); box-shadow: var(--sh-ink-4); z-index: 300; }
.player-card__sleep-custom { display: flex; gap: var(--sp-1); padding: var(--sp-1); }
.player-card__sleep-custom input { width: 64px; padding: 2px 6px; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm); color: var(--l-text); }
.player-card__volume { position: relative; z-index: 1; display: flex; align-items: center; gap: var(--sp-2); width: 88%; padding-top: var(--sp-2); border-top: var(--stroke) solid rgb(15 23 42 / 0.08); border-top: var(--stroke) solid color-mix(in srgb, var(--l-text) 8%, transparent); }
.player-card__vol { flex: 1; height: 5px; accent-color: var(--l-primary); cursor: pointer; }
.player-card__vol-pct { font-size: var(--fs-caption); color: var(--l-text-dim); min-width: 34px; text-align: right; font-variant-numeric: tabular-nums; }

/* 右:播放列表卡 */
.playlist-card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-4);
  min-width: 0;
  border-radius: var(--radius-xl);
  border: var(--stroke) solid var(--l-outline);
  background:
    radial-gradient(120% 120% at 100% 0%, color-mix(in srgb, var(--l-primary) 8%, transparent) 0%, transparent 52%),
    var(--l-surface);
}
.playlist-card__head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; }
.playlist-card__title { font-size: var(--fs-md); }
.playlist-card__title span { font-size: var(--fs-caption); color: var(--l-text-dim); font-weight: 400; }
.playlist-card__tools { display: flex; align-items: center; gap: var(--sp-2); }
.playlist-card__filter { width: 180px; }
.playlist-card__lib { width: 132px; }
.playlist-card__chips { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.playlist-card__chips :deep(.ln-btn:last-child) { margin-left: auto; }
.pl-new { font-size: var(--fs-caption); color: var(--l-text-dim); padding: 2px 10px; border-radius: var(--radius-pill); border: var(--stroke) dashed var(--l-outline); }
.pl-new:hover { color: var(--l-primary); border-color: var(--l-primary); }
.pl-new-form { display: flex; align-items: center; gap: var(--sp-2); }
.pl-new-form input { flex: 1; min-width: 0; height: 34px; padding: 0 var(--sp-3); background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); color: var(--l-text); font-size: var(--fs-sm); }
.playlist-card__list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  max-height: 60vh;
  overflow-y: auto;
  padding: var(--sp-1);
  border-radius: var(--radius-md);
  background: var(--l-ink); /* fallback: color-mix 不支持时 */
  background: var(--l-ink);  background: color-mix(in srgb, var(--l-ink) 38%, transparent);
}
.trow { display: flex; align-items: center; gap: var(--sp-2); min-height: var(--touch-target); padding: var(--sp-1) var(--sp-2); border-radius: var(--radius-md); border-left: 2px solid transparent; cursor: pointer; }
.trow:hover { background: var(--l-surface-high); }
.trow--playing { background: rgb(40 91 200 / 0.10); background: color-mix(in srgb, var(--l-primary) 10%, transparent); border-left-color: var(--l-primary); }
.trow__idx { width: 24px; flex: none; text-align: center; font-size: var(--fs-caption); color: var(--l-text-dim); font-variant-numeric: tabular-nums; }
.trow--playing .trow__idx { color: var(--l-primary); font-size: var(--fs-md); }
.trow__name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.trow__meta { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.trow__ext { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); background: var(--l-surface-high); border-radius: var(--radius-sm); padding: 1px 4px; }
.trow__fav { flex: none; width: 24px; font-size: var(--fs-md); color: var(--l-outline); opacity: 0; }
.trow:hover .trow__fav, .trow__fav--on { opacity: 1; }
.trow__fav--on { color: var(--l-amber); }
.trow__add { flex: none; width: 24px; font-size: var(--fs-md); color: var(--l-text-dim); opacity: 0; }
.trow:hover .trow__add { opacity: 1; }
.trow__add:hover { color: var(--l-primary); }

.music__loading { align-self: center; margin: var(--sp-8) 0; }

/* 已有数据时的加载失败:内联提示条 + 重试(不整块替换列表) */
.music__inline-error {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
}
.music__inline-error > span { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

/* 加入歌单选择器 */
.pl-pick { display: flex; flex-direction: column; gap: var(--sp-2); }
.pl-pick__song { font-size: var(--fs-sm); color: var(--l-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pl-pick__new { display: flex; gap: var(--sp-2); }
.pl-pick__input { flex: 1; min-width: 0; padding: 6px 10px; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm); color: var(--l-text); }
.pl-pick__label { font-size: var(--fs-caption); color: var(--l-text-dim); margin-top: var(--sp-1); }
.pl-pick__item { display: flex; align-items: center; gap: var(--sp-2); padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); background: var(--l-surface-high); text-align: left; color: var(--l-text); }
.pl-pick__item:hover { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)); }
.pl-pick__name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.pl-pick__count { flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.pl-pick__empty { padding: var(--sp-3) 0; font-size: var(--fs-sm); color: var(--l-text-dim); }

/* 嵌进媒体库时:撑满内容区、不再拉满视口高度(外层已有滚动) */
.music--embedded { flex: 1 1 0; min-height: 0; height: auto; padding-bottom: 0; overflow: hidden; gap: var(--sp-2); }
.music--embedded .music-hero { flex: 1 1 0; min-height: 0; }
.music--embedded .player-card,
.music--embedded .playlist-card { min-height: 0; overflow: hidden; }
.music--embedded .playlist-card__list { flex: 1 1 0; min-height: 0; max-height: none; overflow-y: auto; }
.music--embedded .vinyl-wrap { max-height: 100%; }

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .music-head__title { font-size: var(--fs-xl); }
}
</style>
