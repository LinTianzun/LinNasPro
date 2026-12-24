<script setup lang="ts">
// 隐私保险箱右侧详情面板:与「我的文件」DetailPanel 同一套视觉骨架,
// 但动作集合是保险箱自己的(打开 / 下载 / 压缩 / 重命名 / 移动 / 复制 / 导出 / 删除)。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { VaultEntry } from '@/api/modules/vault'
import { fileIcon, fileTypeLabel, fmtSize, fmtTime } from '@/lib/format'

const props = defineProps<{
  /** 当前选中条目;为空时面板显示范围摘要(常驻模式) */
  entry: VaultEntry | null
  /** 条目所在相对目录("" = 保险箱根) */
  dirPath: string
  /** 缩略图地址(不可缩略时为空串) */
  thumb: string
  /** 额外的范围动作(如「加入系列」「从系列移除」) */
  extra?: { key: string; label: string; icon?: string }[]
  /** 无选中条目时的摘要 */
  summary?: { label: string; where: string; dirs: number; files: number; bytes: number }
}>()

const emit = defineEmits<{
  close: []
  action: [key: string]
}>()

const kindLabel = computed(() => (props.entry?.isDir ? '文件夹' : fileTypeLabel(props.entry?.name ?? '')))
const sizeText = computed(() => (!props.entry || props.entry.isDir ? '—' : fmtSize(props.entry.size)))
const whereText = computed(() => (props.dirPath ? `/${props.dirPath}` : '/'))
/** 条目自身的相对路径(相对保险箱根,多根时带 lib:<库ID>/ 前缀)。 */
const relPathText = computed(() => (props.entry?.path ? `/${props.entry.path}` : '/'))
const sumDirs = computed(() => props.summary?.dirs ?? 0)
const sumFiles = computed(() => props.summary?.files ?? 0)
const sumBytes = computed(() => props.summary?.bytes ?? 0)
</script>

<template>
  <aside class="vdpanel" data-testid="vault-detail" title="详情">
    <div class="vdpanel__hd">
      <span class="vdpanel__hd-t">详情</span>
      <button
        v-if="entry"
        class="vdpanel__x"
        type="button"
        title="取消选择"
        data-testid="vault-detail-close"
        @click="emit('close')"
      >
        <LnIcon name="x" :size="14" />
      </button>
    </div>

    <template v-if="entry">
      <div v-if="!entry.isDir" class="vdpanel__prev" :class="{ 'vdpanel__prev--empty': !thumb }">
        <img loading="lazy" v-if="thumb" :src="thumb" alt="" decoding="async" />
        <LnIcon v-else :name="fileIcon(entry.name, false)" :size="34" />
      </div>
      <div v-else class="vdpanel__dirline">
        <LnIcon name="folder" :size="16" />
        <span>文件夹</span>
      </div>

      <div class="vdpanel__name" :title="entry.name">{{ entry.name }}</div>

      <dl class="vdpanel__rows">
        <div><dt>类型</dt><dd>{{ kindLabel }}</dd></div>
        <div v-if="entry.libName"><dt>存储库</dt><dd :title="entry.libName">{{ entry.libName }}</dd></div>
        <div><dt>大小</dt><dd>{{ sizeText }}</dd></div>
        <div><dt>修改</dt><dd>{{ fmtTime(entry.modTime) }}</dd></div>
        <div><dt>相对路径</dt><dd class="vdpanel__path" :title="relPathText">{{ relPathText }}</dd></div>
        <div><dt>所在目录</dt><dd class="vdpanel__path" :title="whereText">{{ whereText }}</dd></div>
      </dl>

      <div class="vdpanel__grid">
        <LnBtn variant="primary" size="sm" block data-testid="vault-act-open" @click="emit('action', 'open')">
          打开
        </LnBtn>
        <LnBtn v-if="!entry.isDir" size="sm" data-testid="vault-act-download" @click="emit('action', 'download')">下载</LnBtn>
        <LnBtn size="sm" data-testid="vault-act-zip" @click="emit('action', 'zip')">压缩</LnBtn>
        <LnBtn size="sm" data-testid="vault-act-rename" @click="emit('action', 'rename')">重命名</LnBtn>
        <LnBtn size="sm" data-testid="vault-act-move" @click="emit('action', 'move')">移动到</LnBtn>
        <LnBtn size="sm" data-testid="vault-act-copy" @click="emit('action', 'copy')">复制到</LnBtn>
        <LnBtn
          v-for="a in extra || []"
          :key="a.key"
          size="sm"
          :data-testid="`vault-act-${a.key}`"
          @click="emit('action', a.key)"
        >{{ a.label }}</LnBtn>
        <LnBtn v-if="!entry.isDir" size="sm" data-testid="vault-act-export" @click="emit('action', 'export')">导出</LnBtn>
        <LnBtn variant="danger" size="sm" block data-testid="vault-act-delete" @click="emit('action', 'delete')">
          删除
        </LnBtn>
      </div>
    </template>

    <div v-else class="vdpanel__sum" data-testid="vault-detail-summary">
      <div class="vdpanel__sum-h" :title="summary?.label">{{ summary?.label || '保险箱' }}</div>
      <dl class="vdpanel__rows">
        <div><dt>文件夹</dt><dd>{{ sumDirs }}</dd></div>
        <div><dt>文件</dt><dd>{{ sumFiles }}</dd></div>
        <div><dt>合计</dt><dd>{{ fmtSize(sumBytes) }}</dd></div>
        <div><dt>位置</dt><dd class="vdpanel__path" :title="summary?.where">{{ summary?.where || '/' }}</dd></div>
      </dl>
      <p class="vdpanel__sum-tip">选中左栏条目后,可在这里查看详情与操作</p>
    </div>
  </aside>
</template>

<style scoped>
/* 与 features/browse/DetailPanel.vue 的 .dpanel 保持同一视觉规格 */
.vdpanel {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  background: var(--l-surface);
}
.vdpanel__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: var(--touch-target);
  padding: 0 var(--sp-3);
}
.vdpanel__hd-t { font-size: var(--fs-caption); font-weight: 600; letter-spacing: 0.04em; color: var(--l-text-dim); }
.vdpanel__x { border: 0; background: transparent; color: var(--l-text-dim); cursor: pointer; padding: 3px; border-radius: var(--radius-sm); }
.vdpanel__x:hover { background: var(--l-surface-high); color: var(--l-text); }
.vdpanel__prev {
  display: grid;
  place-items: center;
  aspect-ratio: 16 / 9;
  margin: var(--sp-3) var(--sp-4);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 3%, var(--l-surface));
  color: var(--l-text-dim);
}
.vdpanel__prev img { width: 100%; height: 100%; object-fit: cover; display: block; }
.vdpanel__prev--empty { color: var(--l-text-dim); }
.vdpanel__dirline {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin: var(--sp-3) var(--sp-4) 0;
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  color: var(--l-primary);
  font-size: var(--fs-caption);
}
.vdpanel__sum { padding-top: var(--sp-2); }
.vdpanel__sum-h {
  padding: var(--sp-2) var(--sp-4);
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vdpanel__sum-tip {
  margin: var(--sp-3) var(--sp-4);
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  line-height: 1.6;
}
.vdpanel__name {
  display: block;
  min-height: 24px;
  padding: 0 var(--sp-4) var(--sp-2);
  overflow: hidden;
  color: var(--l-text);
  font-size: var(--fs-md);
  font-weight: 600;
  line-height: 24px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vdpanel__rows { margin: 0; padding: 0 var(--sp-4); display: flex; flex-direction: column; }
.vdpanel__rows > div {
  display: flex;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: 7px 0;
  border-bottom: var(--stroke) dashed var(--l-outline);
  font-size: var(--fs-caption);
}
.vdpanel__rows > div:last-child { border-bottom: 0; }
.vdpanel__rows dt { color: var(--l-text-dim); flex: none; }
.vdpanel__rows dd {
  margin: 0;
  color: var(--l-text);
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-align: right;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vdpanel__path { font-size: var(--fs-caption); }
.vdpanel__grid { display: grid; grid-template-columns: 1fr 1fr; gap: var(--sp-2); padding: var(--sp-3) var(--sp-4) var(--sp-4); }
</style>
