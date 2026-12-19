<script setup lang="ts">
// 多选工具条：浮层形态，复制 / 合并转发 / 归档 / 导出 MD / 批量下载 / 删除 / 取消。
import LnIcon from '@/components/ui/LnIcon.vue'

withDefaults(defineProps<{
  count: number
  busy?: boolean
}>(), { busy: false })

const emit = defineEmits<{
  selectAll: []
  copy: []
  forward: []
  archive: []
  exportMd: []
  download: []
  del: []
  cancel: []
}>()
</script>

<template>
  <div class="mtool">
    <span class="mtool__count">已选 <b>{{ count }}</b></span>
    <span role="button" tabindex="0" title="全选" @click="emit('selectAll')" @keydown.enter.stop.prevent="emit('selectAll')"><LnIcon name="check" :size="14" />全选</span>
    <span role="button" tabindex="0" title="复制" @click="emit('copy')" @keydown.enter.stop.prevent="emit('copy')"><LnIcon name="copy" :size="14" />复制</span>
    <span role="button" tabindex="0" class="mtool__forward" title="合并转发" @click="emit('forward')" @keydown.enter.stop.prevent="emit('forward')"><LnIcon name="link" :size="14" />合并转发</span>
    <span role="button" tabindex="0" title="归档" @click="emit('archive')" @keydown.enter.stop.prevent="emit('archive')"><LnIcon name="file" :size="14" />归档</span>
    <span role="button" tabindex="0" title="导出 MD" @click="emit('exportMd')" @keydown.enter.stop.prevent="emit('exportMd')"><LnIcon name="download" :size="14" />导出 MD</span>
    <span role="button" tabindex="0" :class="{ 'mtool__off': busy }" :aria-disabled="busy" title="批量下载" @click="!busy && emit('download')"><LnIcon name="download" :size="14" />下载</span>
    <span role="button" tabindex="0" class="mtool__danger" :class="{ 'mtool__off': !count || busy }" :aria-disabled="!count || busy" title="删除" @click="count && !busy && emit('del')"><LnIcon name="trash" :size="14" />删除</span>
    <span role="button" tabindex="0" title="取消" @click="emit('cancel')" @keydown.enter.stop.prevent="emit('cancel')"><LnIcon name="x" :size="14" />取消</span>
  </div>
</template>

<style scoped>
.mtool { position: absolute; top: 64px; left: 50%; transform: translateX(-50%); display: flex; align-items: center; gap: 6px; background: var(--l-ink); color: var(--l-on-primary); padding: 6px 10px 6px 14px; border-radius: var(--radius-pill); border: 1px solid var(--l-outline); box-shadow: var(--sh-ink-3); z-index: 40; font-size: var(--fs-xs); max-width: calc(100% - 32px); overflow-x: auto; }
.mtool__count { white-space: nowrap; margin-right: 2px; }
.mtool__count b { color: var(--l-primary); }
.mtool [role="button"] { border: none; background: var(--l-surface-high); color: var(--l-text); padding: 5px 10px; border-radius: var(--radius-pill); font-size: var(--fs-xs); cursor: pointer; display: flex; align-items: center; gap: 4px; white-space: nowrap; }
.mtool [role="button"]:hover { background: var(--l-surface); color: var(--l-primary); }
.mtool [role="button"].mtool__off { opacity: 0.45; cursor: not-allowed; }
.mtool__forward { background: var(--l-primary) !important; color: var(--l-on-primary) !important; }
.mtool__danger { background: var(--l-danger) !important; color: var(--l-on-primary) !important; }
</style>
