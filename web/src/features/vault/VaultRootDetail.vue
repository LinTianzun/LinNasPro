<script setup lang="ts">
// 保险箱「存储库总览」右侧详情面板:选中一张根卡时展示该存储库保险箱的
// 名称 / 绝对路径 / 文件数 / 已占用 / 总容量 / 占用比例 / 可写性 / 可用状态,
// 并提供「打开保险箱 / 刷新」。与 VaultDetail.vue(条目语义)分开承载,
// 避免把「条目」硬塞进「存储库」概念里。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { VaultRootStat } from '@/api/modules/vault'
import { fmtSize } from '@/lib/format'
import { rootCapacityText, rootPctText, rootUsedPct, rootWritableText } from './vaultRootSelect'

const props = defineProps<{
  /** 当前选中的存储库;为空时显示总览摘要 */
  root: VaultRootStat | null
  /** 该存储库保险箱目录的绝对路径(来自 /api/settings 的 vaultRoots,可能拿不到) */
  dir: string
  /** 已占用量文案(父级 rootUsageText:保险箱已占用 X / 共 Y) */
  usageText: string
  /** 占用百分比 0-100(父级 rootPct;0 容量时为 0) */
  pct: number
  /** 总存储库数量(未选中摘要用) */
  total?: number
}>()

const emit = defineEmits<{
  open: []
  refresh: []
  close: []
}>()

const title = computed(() => (props.root ? (props.root.id ? props.root.name : '默认保险箱') : '存储库总览'))
const statusText = computed(() => (props.root ? (props.root.available ? '可用' : '不可用') : ''))
/** 不可用时给出原因文案(存储库被移除 / 目录不存在都无法访问)。 */
const reasonText = computed(() =>
  props.root && !props.root.available ? '目录不存在或无法访问(存储库可能已移除)' : '',
)
const filesText = computed(() => {
  if (!props.root) return '—'
  return props.root.available ? `${props.root.files} 个文件` : '—'
})
const usedText = computed(() => {
  if (!props.root) return '—'
  return props.root.available ? fmtSize(props.root.usedBytes || 0) : '—'
})
const totalText = computed(() => {
  if (!props.root || !props.root.available || props.root.totalBytes <= 0) return '—'
  return fmtSize(props.root.totalBytes)
})
/** 占用比例:0 容量 / 不可用都显示「—」(任务口径)。 */
const pctText = computed(() =>
  props.root && props.root.available ? rootPctText(props.pct, props.root.totalBytes) : '—',
)
/** 容量一句话:与卡片同一口径「保险箱已占用 X / 共 Y」,保持单一措辞。 */
const capacityText = computed(() => (props.root ? rootCapacityText(props.root, fmtSize) : props.usageText))
const writableText = computed(() =>
  props.root ? rootWritableText(props.root.writable, props.root.available) : '—',
)
/** 占用条宽度:按纯函数算,避免父级 pct 与本地 total 不一致。 */
const barPct = computed(() => (props.root ? rootUsedPct(props.root) : 0))
const whereText = computed(() => props.dir || '—')
</script>

<template>
  <aside class="vrd" data-testid="vault-root-detail" title="存储库详情">
    <div class="vrd__hd">
      <span class="vrd__hd-t">存储库详情</span>
      <LnBtn
        v-if="root"
        variant="ghost"
        size="sm"
        class="vrd__x"
        icon="x"
        title="取消选择"
        data-testid="vault-root-detail-close"
        @click="emit('close')"
      />
    </div>

    <template v-if="root">
      <div class="vrd__hero">
        <span class="vrd__icon" :class="{ 'vrd__icon--primary': !root.id }">
          <LnIcon name="folder" :size="26" />
        </span>
        <div class="vrd__hero-main">
          <div class="vrd__name" :title="title" data-testid="vault-root-detail-name">{{ title }}</div>
          <div class="vrd__cap" data-testid="vault-root-detail-usage">{{ capacityText }}</div>
          <span
            class="vrd__status"
            :class="{ 'vrd__status--off': !root.available }"
            data-testid="vault-root-detail-status"
          >{{ statusText }}</span>
        </div>
      </div>

      <dl class="vrd__rows">
        <div><dt>绝对路径</dt><dd class="vrd__path" data-testid="vault-root-detail-dir" :title="whereText">{{ whereText }}</dd></div>
        <div><dt>文件数</dt><dd data-testid="vault-root-detail-files">{{ filesText }}</dd></div>
        <div><dt>已占用</dt><dd data-testid="vault-root-detail-used">{{ usedText }}</dd></div>
        <div><dt>总容量</dt><dd data-testid="vault-root-detail-total">{{ totalText }}</dd></div>
        <div><dt>占用比例</dt><dd data-testid="vault-root-detail-pct">{{ pctText }}</dd></div>
        <div><dt>可写性</dt><dd data-testid="vault-root-detail-writable">{{ writableText }}</dd></div>
      </dl>

      <p v-if="reasonText" class="vrd__reason" data-testid="vault-root-detail-reason">{{ reasonText }}</p>

      <div class="vrd__bar"><span :style="{ width: barPct + '%' }" /></div>

      <div class="vrd__grid">
        <LnBtn
          variant="primary"
          size="sm"
          block
          :disabled="!root.available"
          data-testid="vault-root-open"
          @click="emit('open')"
        >打开保险箱</LnBtn>
        <LnBtn size="sm" block data-testid="vault-root-refresh" @click="emit('refresh')">刷新</LnBtn>
      </div>
    </template>

    <div v-else class="vrd__sum" data-testid="vault-root-summary">
      <div class="vrd__sum-h">存储库总览</div>
      <dl class="vrd__rows">
        <div><dt>存储库</dt><dd>{{ total ?? 0 }} 个</dd></div>
      </dl>
      <p class="vrd__sum-tip">单击选中存储库查看用量与目录,双击进入该库的保险箱</p>
    </div>
  </aside>
</template>

<style scoped>
/* 与 VaultDetail.vue 的 .vdpanel 同一视觉骨架(扁平:描边 + 底色,不加 box-shadow) */
.vrd {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  background: var(--l-surface);
}
.vrd__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: var(--touch-target);
  padding: 0 var(--sp-3);
}
.vrd__hd-t { font-size: var(--fs-caption); font-weight: 600; letter-spacing: 0.04em; color: var(--l-text-dim); }
.vrd__x { border: 0; background: transparent; color: var(--l-text-dim); cursor: pointer; padding: 3px; border-radius: var(--radius-sm); }
.vrd__x:hover { background: var(--l-surface-high); color: var(--l-text); }
.vrd__hero {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-4) var(--sp-3);
}
.vrd__icon {
  flex: none;
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: var(--radius-md);
  color: var(--l-primary);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
}
.vrd__icon--primary { color: var(--l-text-dim); background: var(--l-surface-high); }
.vrd__hero-main { flex: 1; min-width: 0; }
.vrd__name {
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vrd__cap {
  margin-top: 2px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vrd__status {
  display: inline-block;
  margin-top: 4px;
  padding: 1px 9px;
  border: var(--stroke) solid var(--l-primary);
  border-radius: var(--radius-pill);
  font-size: var(--fs-xs);
  color: var(--l-primary);
}
.vrd__status--off { border-color: var(--l-outline); color: var(--l-text-dim); }
.vrd__rows { margin: 0; padding: 0 var(--sp-4); display: flex; flex-direction: column; }
.vrd__rows > div {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: 7px 0;
  border-bottom: var(--stroke) dashed var(--l-outline);
  font-size: var(--fs-caption);
}
.vrd__rows > div:last-child { border-bottom: 0; }
.vrd__rows dt { color: var(--l-text-dim); flex: none; }
.vrd__rows dd {
  margin: 0;
  color: var(--l-text);
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-align: right;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vrd__path { font-size: var(--fs-caption); }
.vrd__reason {
  margin: var(--sp-2) var(--sp-4) 0;
  padding: 6px 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  line-height: 1.5;
}
.vrd__bar {
  margin: var(--sp-2) var(--sp-4) 0;
  height: 5px;
  border-radius: var(--radius-pill);
  background: var(--l-outline);
  overflow: hidden;
}
.vrd__bar > span { display: block; height: 100%; border-radius: var(--radius-pill); background: var(--l-primary); }
.vrd__grid { display: grid; grid-template-columns: 1fr 1fr; gap: var(--sp-2); padding: var(--sp-3) var(--sp-4) var(--sp-4); }
.vrd__sum { padding-top: var(--sp-2); }
.vrd__sum-h {
  padding: var(--sp-2) var(--sp-4);
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
}
.vrd__sum-tip {
  margin: var(--sp-3) var(--sp-4);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
</style>
