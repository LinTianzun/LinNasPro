<script setup lang="ts">
// 面包屑:库名 + 各级目录;支持拖拽条目到某一级完成移动,以及点击右侧箭头展开同级目录。
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'

export interface CrumbDir {
  name: string
  isDir: boolean
}

const props = withDefaults(
  defineProps<{
    path: string
    libName: string
    /** 传入后每级右侧出现箭头,可展开同级目录快速跳转(需要列目录的能力) */
    listDirs?: (vpath: string) => Promise<CrumbDir[]>
    /** 原始分段 → 展示名(如保险箱多根时的 "lib:lib2" → 存储库名) */
    segmentLabels?: Record<string, string>
    /** 追加在路径末尾的虚拟层级(如保险箱「系列」层),点击同样 emit navigate */
    trailing?: { label: string; vpath: string }[]
    /** 可选:最前面追加一级「全部存储库」入口,点击 emit navigate('') 回到根总览 */
    rootLabel?: string
  }>(),
  { listDirs: undefined, segmentLabels: undefined, trailing: undefined, rootLabel: '' },
)
const emit = defineEmits<{ navigate: [vpath: string]; dropOn: [e: DragEvent, vpath: string] }>()

interface Crumb {
  label: string
  vpath: string
}

const crumbs = computed<Crumb[]>(() => {
  const libId = props.path.split('/')[1] ?? ''
  const out: Crumb[] = [{ label: props.libName || libId, vpath: `/${libId}` }]
  const segs = props.path.split('/').slice(2).filter(Boolean)
  let acc = `/${libId}`
  for (const s of segs) {
    acc += `/${s}`
    out.push({ label: props.segmentLabels?.[s] ?? s, vpath: acc })
  }
  // 追加虚拟层级(不参与路径拼接,仅用于展示与点击回调)。
  for (const t of props.trailing ?? []) out.push({ label: t.label, vpath: t.vpath })
  return out
})

function allowDrop(e: DragEvent) {
  e.preventDefault()
}
function onDrop(e: DragEvent, vpath: string) {
  e.preventDefault()
  emit('dropOn', e, vpath)
}

// ---------- 同级目录下拉 ----------
interface Sibling {
  label: string
  vpath: string
  current: boolean
}
const openAt = ref(-1)
const siblings = ref<Sibling[]>([])
const loading = ref(false)
const pos = ref({ x: 0, y: 0 })
let anchor: HTMLElement | null = null

function parentOf(vpath: string): string {
  const i = vpath.lastIndexOf('/')
  return i > 0 ? vpath.slice(0, i) : vpath
}

/** 用 getBoundingClientRect 定位:面包屑在头部,浮层必须 fixed 才不会被 overflow 裁掉。 */
function place() {
  if (!anchor) return
  const r = anchor.getBoundingClientRect()
  pos.value = { x: Math.round(r.left), y: Math.round(r.bottom + 4) }
}

async function openSiblings(i: number, ev: MouseEvent) {
  if (!props.listDirs) return
  const el = ev.currentTarget as HTMLElement
  if (openAt.value === i) {
    close()
    return
  }
  openAt.value = i
  anchor = el
  place()
  siblings.value = []
  loading.value = true
  const cur = crumbs.value[i]
  try {
    const list = await props.listDirs(parentOf(cur.vpath))
    if (openAt.value !== i) return
    const dirs = list
      .filter((d) => d.isDir)
      .map<Sibling>((d) => {
        const vpath = `${parentOf(cur.vpath).replace(/\/$/, '')}/${d.name}`
        return { label: d.name, vpath, current: vpath === cur.vpath }
      })
    siblings.value = [{ label: cur.label, vpath: cur.vpath, current: true }, ...dirs.filter((d) => !d.current)]
  } catch {
    siblings.value = [{ label: cur.label, vpath: cur.vpath, current: true }]
  } finally {
    loading.value = false
  }
}

function close() {
  openAt.value = -1
  siblings.value = []
  loading.value = false
  anchor = null
}

function pick(s: Sibling) {
  close()
  emit('navigate', s.vpath)
}

function onDown(ev: PointerEvent) {
  if (openAt.value < 0) return
  const t = ev.target as HTMLElement
  if (t.closest('.crumbs__pop') || t.closest('.crumbs__caret')) return
  close()
}
function onKey(ev: KeyboardEvent) {
  if (ev.key === 'Escape' && openAt.value >= 0) {
    ev.stopPropagation()
    close()
  }
}

watch(
  () => props.path,
  () => close(),
)
onBeforeUnmount(() => {
  window.removeEventListener('pointerdown', onDown, true)
  window.removeEventListener('keydown', onKey, true)
  window.removeEventListener('scroll', place, true)
  window.removeEventListener('resize', place)
})
import { onMounted } from 'vue'
onMounted(async () => {
  window.addEventListener('pointerdown', onDown, true)
  window.addEventListener('keydown', onKey, true)
  window.addEventListener('scroll', place, true)
  window.addEventListener('resize', place)
  await nextTick()
})
</script>

<template>
  <nav class="crumbs" data-testid="breadcrumb" aria-label="路径">
    <template v-if="rootLabel">
      <span class="crumbs__cell">
        <LnBtn variant="ghost" size="sm" icon="drive" class="crumbs__root" data-testid="crumb-root" @click="emit('navigate', '')">{{ rootLabel }}</LnBtn>
      </span>
      <span class="crumbs__sep" aria-hidden="true"><LnIcon name="chevron-right" :size="14" /></span>
    </template>
    <template v-for="(c, i) in crumbs" :key="c.vpath">
      <span v-if="i > 0" class="crumbs__sep"><LnIcon name="chevron-right" :size="14" /></span>
      <span class="crumbs__cell">
        <button
          class="crumbs__item"
          :class="{ 'crumbs__item--current': i === crumbs.length - 1 }"
          type="button"
          @click="emit('navigate', c.vpath)"
          @dragover="allowDrop"
          @drop="onDrop($event, c.vpath)"
        >
          {{ c.label }}
        </button>
        <button
          v-if="listDirs"
          class="crumbs__caret"
          :class="{ 'crumbs__caret--on': openAt === i }"
          type="button"
          :aria-label="`展开「${c.label}」的同级目录`"
          :aria-expanded="openAt === i"
          :data-testid="`crumb-caret-${i}`"
          @click="openSiblings(i, $event)"
        >
          <LnIcon name="chevron-down" :size="13" />
        </button>
      </span>
    </template>
  </nav>

  <Teleport to="body">
    <div v-if="openAt >= 0" class="crumbs__pop ln-pop" :style="{ left: pos.x + 'px', top: pos.y + 'px' }" data-testid="crumb-menu">
      <p class="crumbs__pop-h ln-pop__head">同级目录</p>
      <div v-if="loading" class="crumbs__pop-loading" data-testid="crumb-menu-loading"><LnSpinner /></div>
      <template v-else>
        <button
          v-for="s in siblings"
          :key="s.vpath"
          class="crumbs__pop-item ln-pop__item"
          :class="{ 'is-on': s.current, 'is-sel': s.current }"
          type="button"
          :data-testid="`crumb-jump-${s.label}`"
          @click="pick(s)"
        >
          <LnIcon :name="s.current ? 'folder' : 'folder'" :size="14" class="ln-pop__icon" />
          <span class="crumbs__pop-label ln-pop__label">{{ s.label }}</span>
          <span v-if="s.current" class="ln-pop__check" aria-hidden="true"><LnIcon name="check" :size="12" /></span>
        </button>
        <p v-if="siblings.length <= 1" class="crumbs__pop-empty">这一级只有它自己</p>
      </template>
    </div>
  </Teleport>
</template>

<style scoped>
.crumbs {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 2px;
  min-width: 0;
}
.crumbs__sep { color: var(--l-text-dim); display: inline-flex; }
.crumbs__cell {
  display: inline-flex;
  align-items: center;
  gap: 0;
  min-width: 0;
}
.crumbs__item {
  padding: 3px var(--sp-2);
  border-radius: var(--radius-pill);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  max-width: 180px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.crumbs .crumbs__root {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 26px;
  min-height: 0;
  padding: 0 var(--sp-2);
  border: 0;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  font-weight: 500;
}
.crumbs .crumbs__root:hover:not(:disabled) {
  transform: none;
  box-shadow: none;
  filter: none;
  background: var(--l-surface-high);
  color: var(--l-text);
}
.crumbs .crumbs__root::after { display: none; }
.crumbs__item:hover { background: var(--l-surface-high); color: var(--l-text); }
.crumbs__item--current { color: var(--l-text); font-weight: 600; }
.crumbs__caret {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 50%;
  color: var(--l-text-dim);
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
.crumbs__cell:hover .crumbs__caret,
.crumbs__caret:focus-visible,
.crumbs__caret--on { opacity: 1; }
.crumbs__caret:hover { background: var(--l-surface-high); color: var(--l-text); }
</style>

<style>
/* 浮层 teleport 到 body,样式不能 scoped */
.crumbs__pop {
  position: fixed;
  z-index: 950;
  min-width: 190px;
  max-width: 300px;
  max-height: 340px;
  overflow: auto;
}
.crumbs__pop-h {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.crumbs__pop-item { width: 100%; }
.crumbs__pop-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.crumbs__pop-empty {
  margin: 0;
  padding: var(--sp-1) var(--sp-2) var(--sp-2);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.crumbs__pop-loading {
  display: flex;
  justify-content: center;
  padding: var(--sp-2);
}
</style>
