<script setup lang="ts">
// 我的文件 · 左范围栏（二级侧边栏）
// 范围（全部文件 + 各存储库） / 按类型 / 我的收藏·我的合集·文件分享·回收站
import { computed, onMounted, ref } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import { fmtSize } from '@/lib/format'
import { overview, type OverviewResp } from '@/api/modules/storage'

type LibInfo = OverviewResp['libs'][number]

export interface RailCounts {
  all: number
  libs: Record<string, number>
  types: Record<string, number>
  favorites: number
  collections: number
  shares: number
  trash: number
}

// libs 由父组件(BrowseView)传入时不再自己请求 /api/overview,避免开页重复请求
const props = withDefaults(
  defineProps<{ active: string; counts?: RailCounts; libs?: LibInfo[] }>(),
  {
    counts: () => ({ all: 0, libs: {}, types: {}, favorites: 0, collections: 0, shares: 0, trash: 0 }),
    libs: () => [],
  },
)
const c = computed(() => props.counts)
const emit = defineEmits<{
  (e: 'select', key: string): void
  (e: 'drop', payload: { key: string; event: DragEvent }): void
}>()

const localLibs = ref<LibInfo[]>([])
const libs = computed(() => (props.libs.length ? props.libs : localLibs.value))

const KINDS = [
  { key: 'doc', label: '文档', icon: 'file' },
  { key: 'image', label: '图片', icon: 'image' },
  { key: 'video', label: '视频', icon: 'video' },
  { key: 'audio', label: '音乐', icon: 'music' },
  { key: 'archive', label: '压缩包', icon: 'archive' },
]

onMounted(async () => {
  if (props.libs.length) return
  try {
    const r = await overview()
    localLibs.value = r.libs ?? []
  } catch {
    localLibs.value = []
  }
})

const enabledLibs = computed(() => libs.value)
function fmtCount(n: number | undefined): string {
  if (!n || n <= 0) return ''
  return n > 9999 ? `${Math.round(n / 1000)}k` : String(n)
}

/** 统一容量口径:全站都用 fmtSize(字节,1024 进位),避免同一数字在左栏显示 0.10 TB、页头显示 97.5 GB。 */
function tb(mb: number): string {
  if (!mb || mb <= 0) return '—'
  return fmtSize(mb * 1024 * 1024)
}
/**
 * 盘符只对 Windows 路径有意义。Linux 的 /mnt/data、macOS 的 /Volumes/x 都不是「本地」,
 * 以前一律拼「本地 · 名称」,两个库就分不清谁是谁,还把名称挤掉一截。
 * 返回空串时模板不渲染盘符,只显示库名。
 */
function driveOf(path: string | undefined): string {
  const m = /^([A-Za-z]):/.exec(path || '')
  return m ? `${m[1].toUpperCase()} 盘` : ''
}
/** 已用容量:只进 title,不再占右侧数字位(见 libCount)。 */
function usedOf(l: LibInfo): string {
  return tb((l.totalMB || 0) - (l.freeMB || 0))
}
/**
 * 左栏右侧数字统一口径 = 文件数,和「全部文件 / 按类型 / 收藏 / 合集 / 分享 / 回收站」一致。
 * 以前库项显示「已用容量」,同一列里一半是容量一半是数量,读起来没法横向比。
 * 容量信息保留在 title 与右侧详情面板,那里有成对的进度条,更适合看容量。
 */
function libCount(l: LibInfo): string {
  return fmtCount(c.value.libs[l.id] ?? l.files)
}
function libTitle(l: LibInfo): string {
  const parts = [l.name, l.path]
  if (l.totalMB) parts.push(`已用 ${usedOf(l)} / 共 ${tb(l.totalMB)}`)
  const n = c.value.libs[l.id] ?? l.files ?? 0
  if (n > 0) parts.push(`${n} 个文件`)
  if (l.offline) parts.push('离线')
  else if (l.readOnly) parts.push('只读')
  return parts.join(' · ')
}
function isOn(key: string): boolean {
  return props.active === key
}
function pick(key: string) {
  emit('select', key)
}

// ---------- 内部拖拽落点(库 / 收藏 / 回收站) ----------
const INTERNAL_MIME = 'application/x-linnaspro-vpaths'
const overKey = ref('')

function hasInternalDrag(e: DragEvent): boolean {
  return Array.from(e.dataTransfer?.types ?? []).includes(INTERNAL_MIME)
}
function onDragOver(key: string, e: DragEvent) {
  if (!hasInternalDrag(e)) return
  e.preventDefault()
  if (e.dataTransfer) e.dataTransfer.dropEffect = 'move'
  overKey.value = key
}
function onDragLeave(key: string) {
  if (overKey.value === key) overKey.value = ''
}
function onDrop(key: string, e: DragEvent) {
  overKey.value = ''
  if (!hasInternalDrag(e)) return
  e.preventDefault()
  emit('drop', { key, event: e })
}
</script>

<template>
  <aside class="rail">
    <div class="rail__sec">
      <p class="rail__title">范围</p>
      <button class="rail__item" data-testid="scope-all" :class="{ 'rail__item--on': isOn('all') }" type="button" @click="pick('all')">
        <LnIcon name="drive" :size="15" />
        <span class="rail__nm">全部文件</span>
        <span v-if="fmtCount(c.all)" class="rail__count">{{ fmtCount(c.all) }}</span>
      </button>
      <button
        v-for="l in enabledLibs"
        :key="l.id"
        class="rail__item rail__item--lib"
        :data-testid="`scope-lib-${l.id}`"
        :class="{ 'rail__item--on': isOn(`lib:${l.id}`), 'rail__item--over': overKey === `lib:${l.id}` }"
        type="button"
        :title="libTitle(l)"
        @click="pick(`lib:${l.id}`)"
        @dragover="onDragOver(`lib:${l.id}`, $event)"
        @dragleave="onDragLeave(`lib:${l.id}`)"
        @drop="onDrop(`lib:${l.id}`, $event)"
      >
        <LnIcon name="drive" :size="15" />
        <span class="rail__nm">
          <span v-if="driveOf(l.path)" class="rail__drive">{{ driveOf(l.path) }}</span>{{ l.name }}
          <small v-if="l.offline" class="rail__flag rail__flag--off">离线</small>
          <small v-else-if="l.readOnly" class="rail__flag">只读</small>
        </span>
        <span v-if="libCount(l)" class="rail__count">{{ libCount(l) }}</span>
      </button>
      <p v-if="!enabledLibs.length" class="rail__hint">还没有启用存储库</p>
    </div>

    <div class="rail__sec">
      <p class="rail__title">按类型</p>
      <button
        v-for="k in KINDS"
        :key="k.key"
        class="rail__item rail__item--sub"
        :data-testid="`scope-kind-${k.key}`"
        :class="{ 'rail__item--on': isOn(`type:${k.key}`) }"
        type="button"
        :title="`跨全部存储库的${k.label}（排除媒体库不可见）`"
        @click="pick(`type:${k.key}`)"
      >
        <LnIcon :name="k.icon" :size="15" />
        <span class="rail__nm">{{ k.label }}</span>
        <span v-if="fmtCount(c.types[k.key])" class="rail__count">{{ fmtCount(c.types[k.key]) }}</span>
      </button>
    </div>

    <div class="rail__divider" />

    <div class="rail__sec">
      <button
        class="rail__item"
        data-testid="scope-favorites"
        :class="{ 'rail__item--on': isOn('favorites'), 'rail__item--over': overKey === 'favorites' }"
        type="button"
        title="把拖入的文件加入收藏"
        @click="pick('favorites')"
        @dragover="onDragOver('favorites', $event)"
        @dragleave="onDragLeave('favorites')"
        @drop="onDrop('favorites', $event)"
      >
        <LnIcon name="star" :size="15" /><span class="rail__nm">我的收藏</span>
        <span v-if="fmtCount(c.favorites)" class="rail__count">{{ fmtCount(c.favorites) }}</span>
      </button>
      <button class="rail__item" data-testid="scope-collections" :class="{ 'rail__item--on': isOn('collections') }" type="button" @click="pick('collections')">
        <LnIcon name="film" :size="15" /><span class="rail__nm">我的合集</span>
        <span v-if="fmtCount(c.collections)" class="rail__count">{{ fmtCount(c.collections) }}</span>
      </button>
      <button class="rail__item" data-testid="scope-shares" :class="{ 'rail__item--on': isOn('shares') }" type="button" @click="pick('shares')">
        <LnIcon name="link" :size="15" /><span class="rail__nm">文件分享</span>
        <span v-if="fmtCount(c.shares)" class="rail__count">{{ fmtCount(c.shares) }}</span>
      </button>
      <button
        class="rail__item"
        data-testid="scope-trash"
        :class="{ 'rail__item--on': isOn('trash'), 'rail__item--over': overKey === 'trash' }"
        type="button"
        title="把拖入的文件移到回收站"
        @click="pick('trash')"
        @dragover="onDragOver('trash', $event)"
        @dragleave="onDragLeave('trash')"
        @drop="onDrop('trash', $event)"
      >
        <LnIcon name="trash" :size="15" /><span class="rail__nm">回收站</span>
        <span v-if="fmtCount(c.trash)" class="rail__count">{{ fmtCount(c.trash) }}</span>
      </button>
    </div>
  </aside>
</template>

<style scoped>
.rail {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  padding: 0;
  background: transparent;
}
.rail__sec { display: flex; flex-direction: column; gap: 1px; }
.rail__title {
  margin: 0 0 4px;
  padding: 0 8px;
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--l-text-dim);
}
.rail__item {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-height: calc(var(--touch-target) - 12px);
  padding: 0 8px;
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  cursor: pointer;
  transition: background var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.rail__item:hover { background: var(--l-surface-high); }
.rail__item > :deep(.ln-ic) { color: var(--l-text-dim); }
.rail__item--on {
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 11%, var(--l-surface));
  color: var(--l-primary);
  font-weight: 600;
}
.rail__item--on > :deep(.ln-ic) { color: var(--l-primary); }
.rail__item--lib { padding-left: 16px; }
.rail__item--sub { padding-left: 8px; }
.rail__nm {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rail__nm small {
  margin-left: 4px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
/* 盘符做成小标:等宽数字,和库名之间留一点气口,不再是「本地 · 名称」那种拼串。 */
.rail__drive {
  display: inline-block;
  margin-right: 5px;
  padding: 0 4px;
  border-radius: var(--radius-xs);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-micro);
  line-height: 15px;
  vertical-align: 1px;
  font-variant-numeric: tabular-nums;
}
/* 选中态:底色用不透明 surface,避免在「主色 11% 底」上再叠一层主色,
   10px 小字 + 双层染色会掉到 WCAG AA 以下(对比度门禁会红)。 */
.rail__item--on .rail__drive {
  background: var(--l-surface);
  color: var(--l-primary);
}
.rail__nm .rail__flag--off { color: var(--l-danger); }
.rail__count {
  flex: none;
  margin-left: auto;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  line-height: 1;
  text-align: right;
  font-variant-numeric: tabular-nums;
}
.rail__item--on .rail__count { color: var(--l-primary); }
.rail__meta {
  flex: none;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  font-variant-numeric: tabular-nums;
}
.rail__letter {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 20px;
  height: 20px;
  border-radius: var(--radius-sm);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
  font-size: var(--fs-xs);
  font-weight: 700;
}
.rail__letter--off {
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.rail__divider {
  height: var(--stroke);
  background: var(--l-outline);
  margin: 0 6px;
}
.rail__hint {
  margin: 4px 8px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.rail__item--over {
  outline: 2px dashed var(--l-primary);
  outline-offset: -2px;
  background: var(--l-surface-high);
}
</style>