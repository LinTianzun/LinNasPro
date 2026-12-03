<script setup lang="ts">
// 库内目录的列表视图:表头(可点列排序)+ 一行一个条目(勾选框/缩略图/名称/大小/时间/更多)。
// 纯展示 + 事件上抛:选中、详情光标、打开、行内菜单与拖拽都由父级决定。
import FileEntry from './FileEntry.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import type { LsEntry } from '@/api/modules/files'
import type { SortDir, SortKey } from '@/stores/browse'

const props = defineProps<{
  entries: LsEntry[]
  /** 当前目录虚拟路径,用于拼每行的 vpath */
  dirPath: string
  /** 已勾选的 vpath 集合 */
  selected: Set<string>
  /** 右侧详情正在展示的条目名 */
  activeName?: string
  /** 键盘光标所在索引,-1 表示无 */
  cursor: number
  /** 是否为「不在媒体库展示」的条目(显示闭眼徽标) */
  isHidden: (vpath: string) => boolean
  /** 当前排序键与方向(列头高亮与箭头) */
  sortKey: SortKey
  sortDir: SortDir
}>()

const emit = defineEmits<{
  open: [e: LsEntry, ev: MouseEvent]
  toggle: [vpath: string]
  menu: [e: LsEntry, ev: MouseEvent]
  dragStart: [e: LsEntry, ev: DragEvent]
  dropOn: [vpath: string, ev: DragEvent]
  /** 点击列头:父级决定「同列切方向 / 换列给默认方向」 */
  sort: [key: SortKey]
}>()

/** 列定义:名称占满剩余宽度,大小/时间各自定宽,与行内列宽对齐。 */
const COLUMNS: { key: SortKey; label: string; cls: string }[] = [
  { key: 'name', label: '名称', cls: 'flist__col--name' },
  { key: 'size', label: '大小', cls: 'flist__col--size' },
  { key: 'time', label: '时间', cls: 'flist__col--time' },
]

/** 目录 + 名称 → 虚拟路径(与 browse store 的 joinPath 一致)。 */
function vpOf(name: string): string {
  return `${props.dirPath.replace(/\/$/, '')}/${name}`
}

/** 列头的可读说明:不套 table 角色(否则 axe 要求 row/columnheader 的父级),用 aria-label 说明当前排序。 */
function ariaLabel(key: SortKey, label: string): string {
  if (props.sortKey !== key) return `${label},点击排序`
  return props.sortDir === 'asc' ? `${label},当前升序,点击切换为降序` : `${label},当前降序,点击切换为升序`
}
</script>

<template>
  <div class="flist" data-testid="file-list">
    <div v-if="entries.length" class="flist__head">
      <span class="flist__sp" aria-hidden="true" />
      <span class="flist__sp flist__sp--icon" aria-hidden="true" />
      <button
        v-for="c in COLUMNS"
        :key="c.key"
        type="button"
        class="flist__col"
        :class="c.cls"
        :aria-label="ariaLabel(c.key, c.label)"
        :data-sort="sortKey === c.key ? sortDir : ''"
        :data-testid="`sort-${c.key}`"
        @click="emit('sort', c.key)"
      >
        {{ c.label }}
        <LnIcon
          v-if="sortKey === c.key"
          :name="sortDir === 'asc' ? 'arrow-up' : 'arrow-down'"
          :size="12"
        />
      </button>
      <span class="flist__sp flist__sp--more" aria-hidden="true" />
    </div>
    <FileEntry
      v-for="(e, i) in entries"
      :key="e.name"
      :entry="e"
      :vpath="vpOf(e.name)"
      mode="list"
      :selected="selected.has(vpOf(e.name))"
      :active="activeName === e.name"
      :hidden="isHidden(vpOf(e.name))"
      :class="{ 'is-cursor': i === cursor && activeName !== e.name }"
      @open="(ev) => emit('open', e, ev)"
      @toggle-select="emit('toggle', vpOf(e.name))"
      @menu="(ev) => emit('menu', e, ev)"
      @drag-start="emit('dragStart', e, $event)"
      @drop-on="(ev) => emit('dropOn', vpOf(e.name), ev)"
    />
  </div>
</template>

<style scoped>
.flist {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
/* 表头与行共用 padding/gap 与列宽:勾选框 17 / 图标 40 / 名称 flex / 大小 84 / 时间 96 / 更多 30 */
.flist__head {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: 0 var(--sp-3) 2px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.flist__sp {
  flex: none;
  width: 17px;
}
.flist__sp--icon {
  width: 40px;
}
.flist__sp--more {
  width: 30px;
}
.flist__col {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  padding: 2px 0;
  border: 0;
  border-radius: var(--radius-sm);
  background: none;
  color: inherit;
  font: inherit;
  cursor: pointer;
}
.flist__col:hover {
  color: var(--l-text);
}
.flist__col--name {
  flex: 1;
  min-width: 0;
  justify-content: flex-start;
}
.flist__col--size {
  width: 84px;
  justify-content: flex-end;
}
.flist__col--time {
  width: 96px;
  justify-content: flex-end;
}
</style>
