<script setup lang="ts">
// 对话空间侧栏底部:收藏 / 归档迷你面板。折叠状态记在 localStorage(按用户,不按会话),
// 列表内容由父级按当前会话传入;删除归档由父级提供撤销,重命名与导出在这里发起。
import { computed, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import type { SpaceMessage } from '@/api/modules/space'
import { filterArchives, loadPrefs, messageHaystack, savePrefs, type SpaceArchive } from './spaceLocalState'

const props = withDefaults(defineProps<{
  stars: SpaceMessage[]
  archives: SpaceArchive[]
  query?: string
  /** 本地状态重置后变更,用来重新读取折叠偏好。 */
  resetKey?: number
}>(), { query: '', resetKey: 0 })

const emit = defineEmits<{
  unstar: [seq: number]
  exportStars: []
  exportArchives: []
  exportArchive: [id: string]
  renameArchive: [id: string, title: string]
  removeArchive: [id: string]
  openArchive: [archive: SpaceArchive]
  importArchives: [text: string]
}>()

function readCollapsed(): { star: boolean; archive: boolean } {
  const p = loadPrefs()
  return { star: !!p.sideStarCollapsed, archive: !!p.sideArchiveCollapsed }
}
const collapsed = ref(readCollapsed())
watch(() => props.resetKey, () => { collapsed.value = readCollapsed() })

function toggle(which: 'star' | 'archive'): void {
  collapsed.value = { ...collapsed.value, [which]: !collapsed.value[which] }
  savePrefs(which === 'star' ? { sideStarCollapsed: collapsed.value.star } : { sideArchiveCollapsed: collapsed.value.archive })
}

const visibleArchives = computed(() => filterArchives(props.archives, props.query))
/** 收藏与归档共用搜索框：按正文 / 引用快照 / 附件名过滤（大小写不敏感）。 */
const visibleStars = computed(() => {
  const q = (props.query || '').trim().toLowerCase()
  if (!q) return props.stars
  return props.stars.filter((m) => messageHaystack(m).includes(q))
})
const importInput = ref<HTMLInputElement | null>(null)
function pickImportFile(): void {
  importInput.value?.click()
}
function onImportFile(ev: Event): void {
  const input = ev.target as HTMLInputElement
  const file = input.files?.[0]
  if (file) {
    void file.text().then((text) => emit('importArchives', text))
  }
  input.value = ''
}
const renameId = ref('')
const renameTitle = ref('')

function beginRename(a: SpaceArchive): void {
  renameId.value = a.id
  renameTitle.value = a.title
}
function commitRename(): void {
  if (renameId.value && renameTitle.value.trim()) emit('renameArchive', renameId.value, renameTitle.value.trim())
  renameId.value = ''
}
function prettyTime(sec: number): string {
  const d = new Date(sec * 1000)
  return Number.isNaN(d.getTime()) ? '' : `${d.getMonth() + 1}/${d.getDate()}`
}
</script>

<template>
  <div class="sap">
    <section class="sap__box">
      <div class="sap__hd">
        <span role="button" tabindex="0" class="sap__title" :aria-expanded="!collapsed.star" @click="toggle('star')" @keydown.enter.prevent="toggle('star')">
          <LnIcon name="chevron-down" :size="13" class="sap__chev" :class="{ off: collapsed.star }" />
          <LnIcon name="star" :size="14" /> 收藏 <em>{{ stars.length }}</em>
        </span>
        <span role="button" tabindex="0" class="sap__act" title="导出收藏" @click="emit('exportStars')" @keydown.enter.prevent="emit('exportStars')">
          <LnIcon name="download" :size="13" />
        </span>
      </div>
      <div v-if="!collapsed.star" class="sap__list">
        <div v-if="stars.length === 0" class="sap__empty">还没有收藏的消息</div>
        <div v-else-if="visibleStars.length === 0" class="sap__empty">没有匹配的收藏</div>
        <div v-for="m in visibleStars" :key="m.seq" class="sap__row">
          <span class="sap__row-tx" :title="m.text || '附件消息'">{{ m.text || '附件消息' }}</span>
          <span role="button" tabindex="0" class="sap__row-act" title="取消收藏" @click="emit('unstar', m.seq)" @keydown.enter.prevent="emit('unstar', m.seq)">
            <LnIcon name="x" :size="12" />
          </span>
        </div>
      </div>
    </section>

    <section class="sap__box">
      <div class="sap__hd">
        <span role="button" tabindex="0" class="sap__title" :aria-expanded="!collapsed.archive" @click="toggle('archive')" @keydown.enter.prevent="toggle('archive')">
          <LnIcon name="chevron-down" :size="13" class="sap__chev" :class="{ off: collapsed.archive }" />
          <LnIcon name="folder" :size="14" /> 归档 <em>{{ archives.length }}</em>
        </span>
        <span role="button" tabindex="0" class="sap__act" title="导入归档 JSON" @click="pickImportFile" @keydown.enter.prevent="pickImportFile">
          <LnIcon name="upload" :size="13" />
        </span>
        <input ref="importInput" type="file" accept=".json,application/json" hidden @change="onImportFile" />
        <span role="button" tabindex="0" class="sap__act" title="导出全部归档" @click="emit('exportArchives')" @keydown.enter.prevent="emit('exportArchives')">
          <LnIcon name="download" :size="13" />
        </span>
      </div>
      <div v-if="!collapsed.archive" class="sap__list">
        <div v-if="archives.length === 0" class="sap__empty">选中消息后可归档成合集</div>
        <div v-else-if="visibleArchives.length === 0" class="sap__empty">没有匹配的归档</div>
        <div v-for="a in visibleArchives" :key="a.id" class="sap__row">
          <template v-if="renameId === a.id">
            <input v-model="renameTitle" class="sap__input" maxlength="40" @keydown.enter.prevent="commitRename" @keydown.esc.stop="renameId = ''" />
            <span role="button" tabindex="0" class="sap__row-act" title="保存名称" @click="commitRename" @keydown.enter.prevent="commitRename"><LnIcon name="check" :size="12" /></span>
          </template>
          <template v-else>
            <span role="button" tabindex="0" class="sap__row-tx" :title="`${a.title} · ${a.items.length} 条`" @click="emit('openArchive', a)" @keydown.enter.prevent="emit('openArchive', a)">
              <LnIcon name="list" :size="12" /> {{ a.title }} <em>{{ prettyTime(a.created) }}</em>
            </span>
            <span role="button" tabindex="0" class="sap__row-act" title="重命名" @click="beginRename(a)" @keydown.enter.prevent="beginRename(a)"><LnIcon name="edit" :size="12" /></span>
            <span role="button" tabindex="0" class="sap__row-act" title="导出" @click="emit('exportArchive', a.id)" @keydown.enter.prevent="emit('exportArchive', a.id)"><LnIcon name="download" :size="12" /></span>
            <span role="button" tabindex="0" class="sap__row-act danger" title="删除" @click="emit('removeArchive', a.id)" @keydown.enter.prevent="emit('removeArchive', a.id)"><LnIcon name="trash" :size="12" /></span>
          </template>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.sap { display: flex; flex-direction: column; gap: 4px; padding: 6px 8px 8px; border-top: var(--stroke) solid var(--l-outline); flex: none; }
.sap__box { border-radius: var(--radius-md); background: var(--l-surface-high); }
.sap__hd { display: flex; align-items: center; justify-content: space-between; gap: 4px; padding: 5px 8px; }
.sap__title { display: inline-flex; align-items: center; gap: 6px; font-size: var(--fs-xs); font-weight: 600; cursor: pointer; color: var(--l-text); }
.sap__title em { font-style: normal; font-weight: 400; color: var(--l-text-dim); }
.sap__chev { color: var(--l-text-dim); transition: transform var(--dur-fast) var(--ease); }
.sap__chev.off { transform: rotate(-90deg); }
.sap__act { display: inline-grid; place-items: center; padding: 2px 4px; border-radius: var(--radius-xs); color: var(--l-text-dim); cursor: pointer; }
.sap__act:hover { color: var(--l-primary); background: var(--l-surface); }
.sap__list { display: flex; flex-direction: column; gap: 2px; max-height: 132px; overflow-y: auto; padding: 0 6px 6px; }
.sap__row { display: flex; align-items: center; gap: 2px; min-width: 0; }
.sap__row-tx { display: inline-flex; align-items: center; gap: 4px; flex: 1; min-width: 0; font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; cursor: pointer; }
.sap__row-tx em { font-style: normal; color: var(--l-text-dim); flex: none; }
.sap__row-act { display: inline-grid; place-items: center; padding: 3px; border-radius: var(--radius-xs); color: var(--l-text-dim); cursor: pointer; opacity: 0; }
.sap__row:hover .sap__row-act, .sap__row-act:focus-visible { opacity: 1; }
.sap__row-act:hover { background: var(--l-surface); color: var(--l-primary); }
.sap__row-act.danger:hover { color: var(--l-danger); }
.sap__empty { font-size: var(--fs-caption); color: var(--l-text-dim); padding: 4px 2px; }
.sap__input { flex: 1; min-width: 0; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-xs); background: var(--l-surface); color: var(--l-text); font-size: var(--fs-caption); padding: 2px 6px; outline: none; }
@media (hover: none) {
  .sap__row-act { opacity: 1; }
}
</style>
