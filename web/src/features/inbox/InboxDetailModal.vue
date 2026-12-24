<script setup lang="ts">
// 收件详情弹窗:封面图标 + 文件信息 + 上传者留言 + 审核操作(入库 / 拒绝 / 撤销 / 下载)。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import { fmtSize } from '@/lib/format'
import { kindIcon, kindOfExt, reviewTimeText, type ReviewRow } from './inboxUi'

const props = defineProps<{
  open: boolean
  row: ReviewRow | null
  targetLabel?: string
  busy?: boolean
}>()
const emit = defineEmits<{
  'update:open': [v: boolean]
  archive: [row: ReviewRow]
  discard: [row: ReviewRow]
  restore: [row: ReviewRow]
  download: [row: ReviewRow]
}>()

const kind = computed(() => kindOfExt(props.row?.ext ?? ''))
const statusText = computed(() => {
  const s = props.row?.status
  return s === 'pending' ? '待审核' : s === 'archived' ? '已入库' : '已拒绝'
})
function targetText(r: ReviewRow): string {
  return props.targetLabel || r.inboxTarget || '—'
}
</script>

<template>
  <LnModal :model-value="open" title="收件详情" width="500px" @update:model-value="emit('update:open', $event)">
    <div v-if="row" class="ibdet">
      <div class="ibdet__cover" :class="`k-${kind}`">
        <div class="ibdet__cover-ic"><LnIcon :name="kindIcon(row.ext)" :size="34" /></div>
        <span class="ibdet__cover-ext">{{ row.ext ? row.ext.toUpperCase() : 'FILE' }}</span>
      </div>
      <div class="ibdet__head">
        <b class="ibdet__name" :title="row.name">{{ row.name }}</b>
        <div class="ibdet__chips">
          <span class="ibdet__chip" :class="`st-${row.status}`">{{ statusText }}</span>
          <span v-if="row.ext" class="ibdet__chip">{{ row.ext.toUpperCase() }}</span>
          <span class="ibdet__chip">{{ fmtSize(row.size) }}</span>
        </div>
      </div>
      <dl class="ibdet__kv">
        <div><dt>来源收集箱</dt><dd>{{ row.inboxName }}</dd></div>
        <div><dt>目标目录</dt><dd :title="targetText(row)">{{ targetText(row) }}</dd></div>
        <div><dt>上传者</dt><dd>{{ row.uploader || '匿名访客' }}</dd></div>
        <div><dt>提交时间</dt><dd>{{ reviewTimeText(row.time) }}</dd></div>
        <div v-if="row.status === 'archived' && row.storedVpath"><dt>入库位置</dt><dd class="mono">{{ row.storedVpath }}</dd></div>
        <div class="wide"><dt>留言</dt><dd>{{ row.message || '未填写留言' }}</dd></div>
      </dl>
      <p v-if="row.status === 'pending'" class="ibdet__note">
        <LnIcon name="info" :size="14" />审核通过后，文件将归档到「{{ targetText(row) }}」
      </p>
      <p v-else-if="row.status === 'archived'" class="ibdet__note ibdet__note--ok">
        <LnIcon name="check" :size="14" />已归档入库{{ row.reviewedBy === 'auto' ? '（免审核自动归档）' : '' }}
      </p>
      <p v-else class="ibdet__note ibdet__note--bad">
        <LnIcon name="x" :size="14" />已拒绝并删除待审核文件，此记录不可恢复
      </p>
    </div>
    <template #footer>
      <template v-if="row">
        <LnBtn size="sm" variant="ghost" icon="download" @click="emit('download', row)">下载</LnBtn>
        <span class="ibdet__sp" />
        <template v-if="row.status === 'pending'">
          <LnBtn size="sm" variant="danger" icon="trash" :loading="busy" @click="emit('discard', row)">拒绝</LnBtn>
          <LnBtn size="sm" variant="primary" icon="check" :loading="busy" @click="emit('archive', row)">入库</LnBtn>
        </template>
        <template v-else-if="row.status === 'archived'">
          <LnBtn size="sm" variant="tonal" icon="undo" :loading="busy" @click="emit('restore', row)">撤销入库</LnBtn>
        </template>
        <LnBtn size="sm" variant="ghost" @click="emit('update:open', false)">关闭</LnBtn>
      </template>
    </template>
  </LnModal>
</template>

<style scoped>
.ibdet { display: flex; flex-direction: column; gap: var(--sp-3); }
.ibdet__cover {
  position: relative; display: grid; place-items: center; height: 150px; border-radius: var(--radius-lg);
  background: var(--l-primary);  background: linear-gradient(140deg, color-mix(in srgb, var(--l-primary) 26%, var(--l-surface)), color-mix(in srgb, var(--l-primary) 8%, var(--l-surface)));
  color: var(--l-primary); overflow: hidden;
}
.ibdet__cover.k-image { background: var(--l-success); background: linear-gradient(140deg, color-mix(in srgb, var(--l-success) 20%, var(--l-surface)), var(--l-surface-high)); color: var(--l-success); }
.ibdet__cover.k-video { background: var(--l-primary); background: linear-gradient(140deg, color-mix(in srgb, var(--l-primary) 24%, var(--l-surface)), var(--l-surface-high)); color: var(--l-primary); }
.ibdet__cover.k-audio { background: var(--l-amber); background: linear-gradient(140deg, color-mix(in srgb, var(--l-amber) 22%, var(--l-surface)), var(--l-surface-high)); color: var(--l-amber); }
.ibdet__cover.k-doc { background: var(--l-success); background: linear-gradient(140deg, color-mix(in srgb, var(--l-success) 16%, var(--l-surface)), var(--l-surface-high)); color: var(--l-success); }
.ibdet__cover.k-archive { background: var(--l-amber); background: linear-gradient(140deg, color-mix(in srgb, var(--l-amber) 22%, var(--l-surface)), var(--l-surface-high)); color: var(--l-amber); }
.ibdet__cover-ic { display: grid; place-items: center; width: 68px; height: 68px; border-radius: var(--radius-xl); background: var(--l-surface); background: color-mix(in srgb, var(--l-surface) 82%, transparent); box-shadow: var(--sh-1); }
.ibdet__cover-ext { position: absolute; top: 10px; right: 10px; padding: 2px 7px; border-radius: var(--radius-xs); background: var(--l-surface); background: color-mix(in srgb, var(--l-surface) 85%, transparent); font-size: var(--fs-caption); font-weight: var(--fw-semibold); letter-spacing: 0.04em; }
.ibdet__head { display: flex; flex-direction: column; gap: 8px; align-items: center; text-align: center; }
.ibdet__name { max-width: 100%; font-size: var(--fs-lg); font-weight: var(--fw-semibold); color: var(--l-text); overflow-wrap: anywhere; }
.ibdet__chips { display: flex; flex-wrap: wrap; justify-content: center; gap: 6px; }
.ibdet__chip { padding: 2px 8px; border-radius: var(--radius-pill); background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption); font-weight: var(--fw-medium); }
.ibdet__chip.st-pending { background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 18%, transparent); color: var(--l-amber); }
.ibdet__chip.st-archived { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 14%, transparent); color: var(--l-success); }
.ibdet__chip.st-rejected { background: var(--l-danger); background: color-mix(in srgb, var(--l-danger) 14%, transparent); color: var(--l-danger); }
.ibdet__kv {
  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 14px; margin: 0;
  padding: var(--sp-3); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); background: var(--l-surface-high);
}
.ibdet__kv > div { min-width: 0; }
.ibdet__kv > div.wide { grid-column: 1 / -1; }
.ibdet__kv dt { font-size: var(--fs-caption); color: var(--l-text-dim); margin-bottom: 2px; }
.ibdet__kv dd { margin: 0; font-size: var(--fs-sm); color: var(--l-text); overflow-wrap: anywhere; line-height: 1.5; }
.ibdet__kv dd.mono { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: var(--fs-caption); }
.ibdet__note { display: flex; align-items: center; gap: 7px; margin: 0; padding: 9px 11px; border-radius: var(--radius-md); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 8%, transparent); color: var(--l-primary); font-size: var(--fs-caption); line-height: 1.5; }
.ibdet__note--ok { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 10%, transparent); color: var(--l-success); }
.ibdet__note--bad { background: var(--l-danger); background: color-mix(in srgb, var(--l-danger) 10%, transparent); color: var(--l-danger); }
.ibdet__sp { flex: 1; }
</style>