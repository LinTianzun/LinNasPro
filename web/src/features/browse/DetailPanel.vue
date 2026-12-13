<script setup lang="ts">
// 右侧详情面板:条目 / 类型行 / 聚合行 / 存储库 四态 + 未选中空态。
// 单一根节点(始终渲染一块 aside),内容与可用操作由 tag 决定;
// 具体动作不在这里实现,统一 emit 给父级,避免与行内菜单两套逻辑漂移。
import { computed, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { KindHit, LsEntry } from '@/api/modules/files'
import type { OverviewResp } from '@/api/modules/storage'
import { fileIcon, fileTypeLabel, fmtInt, fmtSize, fmtTime } from '@/lib/format'
import type { DetailTag } from './useDetailPanel'
import type { AggAction, AggRow } from './agg'

type LibInfo = OverviewResp['libs'][number]

const props = defineProps<{
  /** 当前详情类型,null = 未选中(空态) */
  tag: DetailTag | null
  entry?: LsEntry | null
  typeRow?: KindHit | null
  aggRow?: AggRow | null
  lib?: LibInfo | null
  /** 条目所在目录(虚拟路径) */
  dirPath: string
  /** 空态:当前范围的摘要(文件夹数 / 文件数 / 合计大小 / 位置) */
  idleSummary: { label: string; where: string; dirs: number; files: number; bytes: number }
  /** 图片/视频条目的真实缩略图 URL;空串或加载失败时回退图标。 */
  previewUrl?: string
  /** 条目是否已在收藏中 */
  favorite: boolean
  /** 当前目录是否只读(隐藏写操作) */
  readonly: boolean
  /** 聚合行可执行的动作(定位 / 恢复 / 彻底删除 / 复制 / 统计 / 撤销) */
  aggActions?: AggAction[]
  /** 聚合行主按钮文案;为空表示该范围没有「打开」语义(如回收站) */
  aggOpenLabel?: string
}>()

const emit = defineEmits<{
  close: []
  /** 条目操作:download / share / fav / rename / move / copy / zip / delete */
  action: [key: string]
  open: []
  revealType: []
  openAgg: []
  aggAction: [key: string]
  enterLib: []
}>()

const TEST_IDS: Record<DetailTag, string> = {
  entry: 'detail',
  type: 'detail-type',
  agg: 'detail-agg',
  lib: 'detail-lib',
}
const testId = computed(() => (props.tag ? TEST_IDS[props.tag] : 'detail-empty'))

// 切换详情时重置失败态,避免上一条加载失败导致下一条一直只显示图标。
const previewFailed = ref(false)
watch(() => props.previewUrl, () => { previewFailed.value = false })
</script>

<template>
  <aside class="dpanel" :data-testid="testId" aria-label="详情">
    <div class="dpanel__hd">
      <span class="dpanel__hd-t">详情</span>
      <button v-if="tag" class="dpanel__x" type="button" title="关闭" data-testid="detail-close" @click="emit('close')">
        <LnIcon name="x" :size="14" />
      </button>
    </div>

    <!-- 跨库类型视图的单条命中 -->
    <template v-if="tag === 'type' && typeRow">
      <div class="dpanel__prev">
        <img
          v-if="props.previewUrl && !previewFailed"
          class="dpanel__prev-img"
          :src="props.previewUrl"
          :alt="typeRow.name"
          data-testid="detail-preview"
          @error="previewFailed = true"
        >
        <LnIcon v-else :name="fileIcon(typeRow.name, false)" :size="34" />
      </div>
      <div class="dpanel__name2" :title="typeRow.name">{{ typeRow.name }}</div>
      <dl class="dpanel__rows">
        <div><dt>存储库</dt><dd>{{ typeRow.libName }}</dd></div>
        <div><dt>目录</dt><dd class="dpanel__path" :title="typeRow.dir">{{ typeRow.dir }}</dd></div>
        <div><dt>大小</dt><dd>{{ fmtSize(typeRow.size) }}</dd></div>
        <div><dt>修改</dt><dd>{{ fmtTime(typeRow.modTime) }}</dd></div>
      </dl>
      <div class="dpanel__grid">
        <LnBtn variant="primary" size="sm" @click="emit('open')">打开</LnBtn>
        <LnBtn size="sm" title="跳到该文件所在的存储库目录" data-testid="detail-reveal" @click="emit('revealType')">定位</LnBtn>
      </div>
    </template>

    <!-- 当前目录里的条目 -->
    <template v-else-if="tag === 'entry' && entry">
      <div class="dpanel__prev" :class="{ 'dpanel__prev--dir': entry.isDir }">
        <img
          v-if="!entry.isDir && props.previewUrl && !previewFailed"
          class="dpanel__prev-img"
          :src="props.previewUrl"
          :alt="entry.name"
          data-testid="detail-preview"
          @error="previewFailed = true"
        >
        <LnIcon v-else :name="entry.isDir ? 'folder' : fileIcon(entry.name, false)" :size="entry.isDir ? 44 : 34" />
      </div>
      <div class="dpanel__name2" :title="entry.name">{{ entry.name }}</div>
      <dl class="dpanel__rows">
        <div><dt>类型</dt><dd>{{ entry.isDir ? '文件夹' : fileTypeLabel(entry.name) }}</dd></div>
        <div><dt>{{ entry.isDir ? '包含' : '大小' }}</dt><dd>{{ entry.isDir ? '—' : fmtSize(entry.size) }}</dd></div>
        <div><dt>修改</dt><dd>{{ fmtTime(entry.modTime) }}</dd></div>
        <div><dt>位置</dt><dd class="dpanel__path" :title="dirPath">{{ dirPath }}</dd></div>
      </dl>
      <div class="dpanel__chips">
        <button v-if="!entry.isDir" class="dpanel__chip" type="button" @click="emit('action', 'download')"><LnIcon name="download" :size="13" />下载</button>
        <button class="dpanel__chip" type="button" @click="emit('action', 'share')"><LnIcon name="link" :size="13" />分享</button>
        <button class="dpanel__chip" type="button" @click="emit('action', 'fav')">
          <LnIcon name="star" :size="13" />{{ favorite ? '取消收藏' : '收藏' }}
        </button>
      </div>
      <div class="dpanel__grid">
        <LnBtn variant="primary" size="sm" @click="emit('open')">打开</LnBtn>
        <LnBtn v-if="!readonly" size="sm" @click="emit('action', 'rename')">重命名</LnBtn>
        <LnBtn v-if="!readonly" size="sm" @click="emit('action', 'move')">移动到</LnBtn>
        <LnBtn v-if="!readonly" size="sm" @click="emit('action', 'copy')">复制到</LnBtn>
        <LnBtn size="sm" @click="emit('action', 'zip')">{{ entry.isDir ? '打包下载' : 'Zip 下载' }}</LnBtn>
        <LnBtn v-if="!readonly" variant="danger" size="sm" @click="emit('action', 'delete')">删除</LnBtn>
      </div>
    </template>

    <!-- 二级聚合范围(收藏 / 合集 / 分享 / 回收站)的一行 -->
    <template v-else-if="tag === 'agg' && aggRow">
      <div class="dpanel__prev" :class="{ 'dpanel__prev--dir': aggRow.isDir }">
        <LnIcon :name="aggRow.isDir ? 'folder' : fileIcon(aggRow.name, false)" :size="aggRow.isDir ? 44 : 34" />
      </div>
      <div class="dpanel__name2" :title="aggRow.name">{{ aggRow.name }}</div>
      <dl class="dpanel__rows">
        <div><dt>类型</dt><dd>{{ aggRow.isDir ? '文件夹' : fileTypeLabel(aggRow.name) }}</dd></div>
        <div v-if="aggRow.size"><dt>大小</dt><dd>{{ fmtSize(aggRow.size) }}</dd></div>
        <div v-if="aggRow.libName"><dt>存储库</dt><dd>{{ aggRow.libName }}</dd></div>
        <div v-if="aggRow.path"><dt>路径</dt><dd class="dpanel__path" :title="aggRow.path">{{ aggRow.path }}</dd></div>
        <div v-if="aggRow.time"><dt>时间</dt><dd>{{ fmtTime(aggRow.time) }}</dd></div>
      </dl>
      <div class="dpanel__grid">
        <LnBtn
          v-if="aggOpenLabel"
          variant="primary"
          size="sm"
          :block="!(aggActions || []).length"
          @click="emit('openAgg')"
        >{{ aggOpenLabel }}</LnBtn>
        <LnBtn
          v-for="a in aggActions || []"
          :key="a.key"
          size="sm"
          :variant="a.danger ? 'danger' : 'tonal'"
          :data-testid="`agg-act-${a.key}`"
          @click="emit('aggAction', a.key)"
        >{{ a.label }}</LnBtn>
      </div>
    </template>

    <!-- 未选中:显示当前目录/范围的摘要,而不是一个大数字 -->
    <template v-else-if="!tag">
      <div class="dpanel__idle">
        <div class="dpanel__idle-ic"><LnIcon name="info" :size="20" /></div>
        <div class="dpanel__idle-h">未选择文件</div>
        <p class="dpanel__idle-tip">在左侧选中条目后,这里会显示预览、元信息与操作。</p>
        <!-- 数据早已由 BrowseView 算好,此前只渲染 where,另外三个数白算了。 -->
        <div
          v-if="props.idleSummary.dirs || props.idleSummary.files || props.idleSummary.bytes"
          class="dpanel__idle-stats"
          data-testid="detail-idle-stats"
        >
          <div><b>{{ fmtInt(props.idleSummary.dirs) }}</b><span>文件夹</span></div>
          <div><b>{{ fmtInt(props.idleSummary.files) }}</b><span>文件</span></div>
          <div><b>{{ fmtSize(props.idleSummary.bytes) }}</b><span>合计</span></div>
        </div>
        <dl class="dpanel__rows dpanel__rows--idle">
          <div><dt>范围</dt><dd :title="idleSummary.label">{{ idleSummary.label }}</dd></div>
          <div><dt>位置</dt><dd class="dpanel__path" :title="idleSummary.where">{{ idleSummary.where }}</dd></div>
        </dl>
      </div>
    </template>

    <!-- 存储库 -->
    <template v-else-if="tag === 'lib' && lib">
      <div class="dpanel__prev dpanel__prev--dir"><LnIcon name="drive" :size="40" /></div>
      <div class="dpanel__name2" :title="lib.name">{{ lib.name }}</div>
      <dl class="dpanel__rows">
        <div><dt>路径</dt><dd :title="lib.path">{{ lib.path }}</dd></div>
        <div><dt>容量</dt><dd>{{ fmtSize((lib.totalMB || 0) * 1024 * 1024) }}</dd></div>
        <div><dt>已用</dt><dd>{{ fmtSize(Math.max(0, (lib.totalMB || 0) - (lib.freeMB || 0)) * 1024 * 1024) }}</dd></div>
        <div><dt>可用</dt><dd>{{ fmtSize((lib.freeMB || 0) * 1024 * 1024) }}</dd></div>
        <div><dt>文件</dt><dd>{{ fmtInt(lib.files || 0) }} 个</dd></div>
        <div><dt>属性</dt><dd>{{ lib.offline ? '离线' : lib.readOnly ? '只读' : '可读写' }}</dd></div>
      </dl>
      <div class="dpanel__grid">
        <LnBtn variant="primary" size="sm" block @click="emit('enterLib')">进入此库</LnBtn>
      </div>
    </template>
  </aside>
</template>

<style scoped>
/* 所有范围共用标题、预览、元信息与操作骨架。 */
.dpanel {
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow-y: auto;
  background: var(--l-surface);
}
.dpanel__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: var(--touch-target);
  padding: 0 var(--sp-3);
}
.dpanel__hd-t { font-size: var(--fs-caption); font-weight: 600; letter-spacing: .04em; color: var(--l-text-dim); }
.dpanel__x { border: 0; background: transparent; color: var(--l-text-dim); cursor: pointer; padding: 3px; border-radius: var(--radius-sm); }
.dpanel__x:hover { background: var(--l-surface-high); color: var(--l-text); }
.dpanel__prev {
  position: relative;
  display: grid;
  place-items: center;
  aspect-ratio: 16 / 9;
  margin: var(--sp-3) var(--sp-4);
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 3%, var(--l-surface));
  color: var(--l-text-dim);
}
.dpanel__prev-img { display: block; width: 100%; height: 100%; min-width: 0; min-height: 0; object-fit: cover; }
.dpanel__prev--dir {
  color: var(--l-primary);
  /* 文件夹(以及库根)没有可预览内容,不要占 16:9 的大空框 */
  aspect-ratio: auto;
  height: 84px;
}
.dpanel__name2 {
  display: block;
  min-height: 24px;
  padding: 0 var(--sp-4) var(--sp-2);
  overflow: hidden;
  color: var(--l-text);
  font-size: var(--fs-lg);
  font-weight: 600;
  line-height: 26px;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dpanel__rows { margin: 0; padding: 0 var(--sp-4); display: flex; flex-direction: column; }
.dpanel__rows > div { display: flex; justify-content: space-between; gap: var(--sp-2); padding: 7px 0; border-bottom: var(--stroke) dashed var(--l-outline); font-size: var(--fs-sm); }
.dpanel__rows > div:last-child { border-bottom: 0; }
.dpanel__rows dt { color: var(--l-text-dim); flex: none; }
.dpanel__rows dd { margin: 0; color: var(--l-text); flex: 1; min-width: 0; overflow: hidden; text-align: right; text-overflow: ellipsis; white-space: nowrap; }
.dpanel__path { font-size: var(--fs-caption); }
.dpanel__chips { display: flex; flex-wrap: wrap; gap: 6px; padding: var(--sp-2) var(--sp-4) 0; }
.dpanel__chip {
  display: inline-flex; align-items: center; gap: 5px; height: 26px; padding: 0 9px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  background: transparent; color: var(--l-text-dim); font-size: var(--fs-caption); cursor: pointer;
}
.dpanel__chip:hover { color: var(--l-primary); border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline)); }
.dpanel__chip:active { transform: scale(0.95); }
.dpanel__chip:active .ln-ic { animation: chip-pop var(--dur) var(--ease-out-expo); }
@keyframes chip-pop {
  0% { transform: scale(1); }
  45% { transform: scale(1.35) rotate(-12deg); }
  100% { transform: scale(1); }
}
@media (prefers-reduced-motion: reduce) {
  .dpanel__chip:active, .dpanel__chip:active .ln-ic { animation: none; transform: none; }
}
.dpanel__grid { display: grid; grid-template-columns: 1fr 1fr; gap: var(--sp-2); padding: var(--sp-3) var(--sp-4) var(--sp-4); }
/* 详情空态(常驻右栏) */
.dpanel__idle { display: flex; flex-direction: column; gap: var(--sp-2); padding: var(--sp-3) var(--sp-3) 0; color: var(--l-text-dim); }
.dpanel__idle-ic { width: 52px; height: 52px; border-radius: var(--radius-md); display: grid; place-items: center;
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface-high)); color: var(--l-primary); }
.dpanel__idle-h {
  padding: 0 2px;
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dpanel__idle-stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--sp-2);
  padding: 0 2px;
}
.dpanel__idle-stats > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: var(--sp-2);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.dpanel__idle-stats b { color: var(--l-text); font-size: var(--fs-md); font-variant-numeric: tabular-nums; }
.dpanel__idle-stats span { color: var(--l-text-dim); font-size: var(--fs-xs); }
.dpanel__rows--idle { padding: 0; margin-top: var(--sp-1); }
.dpanel__idle-tip { padding: 0 2px; font-size: var(--fs-xs); line-height: 1.7; color: var(--l-text-dim); }
@media (max-width: 900px) {
  /* 触控目标不小于 44px */
  .dpanel__chip { min-height: var(--touch-target); }
}
</style>
