<script setup lang="ts">
// 右侧详情面板:条目 / 类型行 / 聚合行 / 存储库 四态 + 未选中空态。
// 视觉按参考图统一为:大圆角预览区 + 名称 + 描边信息卡 + 胶囊快捷操作 + 两列动作网格。
// 具体动作不在这里实现,统一 emit 给父级,避免与行内菜单两套逻辑漂移。
import { computed, ref, watch } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { KindHit, LsEntry } from '@/api/modules/files'
import type { OverviewResp } from '@/api/modules/storage'
import { fileIcon, fileKind, fileTypeLabel, fmtInt, fmtSize, fmtTime } from '@/lib/format'
import type { DetailTag } from './useDetailPanel'
import type { AggAction, AggRow } from './agg'
import AggStatusTag from './AggStatusTag.vue'

type LibInfo = OverviewResp['libs'][number]

const props = withDefaults(
  defineProps<{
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
    /** 空态第三行「操作」的提示文案 */
    idleHint?: string
    /** 图片/视频条目的真实缩略图 URL;空串或加载失败时回退图标。 */
    previewUrl?: string
    /** 条目是否已在收藏中 */
    favorite: boolean
    /** 当前目录是否只读(隐藏写操作) */
    readonly: boolean
    /** 文件夹详情里的「包含 N 项」(来自 /api/info 异步统计;未就绪时为 null) */
    dirCount?: number | null
    /** 条目是否在媒体库中隐藏 */
    hidden?: boolean
    /** 空态是否展示「新建 / 上传」按钮(需在可写存储库目录内) */
    showIdleActions?: boolean
    /** 聚合行可执行的动作(定位 / 恢复 / 彻底删除 / 复制 / 统计 / 撤销) */
    aggActions?: AggAction[]
    /** 聚合行主按钮文案;为空表示该范围没有「打开」语义(如回收站) */
    aggOpenLabel?: string
    /** 合集详情的封面拼贴(显式封面或合集内图片/视频条目,最多 4 张) */
    aggCovers?: string[]
  }>(),
  { idleHint: '双击可打开', showIdleActions: false, hidden: false, dirCount: null, aggCovers: () => [] },
)

const emit = defineEmits<{
  close: []
  /** 条目操作:download / share / fav / rename / move / copy / zip / delete */
  action: [key: string]
  open: []
  revealType: []
  openAgg: []
  aggAction: [key: string]
  enterLib: []
  /** 空态快捷动作:新建文件夹 / 上传文件 */
  mkdir: []
  upload: []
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

const entryIsVideo = computed(() => !!props.entry && !props.entry.isDir && fileKind(props.entry.name) === 'video')
/** 仅图片/视频/音频的预览区可点击直接打开;文档等不支持预览的类型保持静态。 */
const entryPreviewable = computed(() => {
  if (!props.entry || props.entry.isDir) return false
  return ['video', 'image', 'audio'].includes(fileKind(props.entry.name))
})

/** 合集详情预览:有媒体封面就拼贴展示,与列表卡片保持同一画面。 */
const aggCoversShown = computed(() => {
  if (!props.aggRow?.collection) return []
  return (props.aggCovers ?? []).filter(Boolean).slice(0, 4)
})
/** 单张封面失败只隐藏该图,其余拼贴与图标兜底不受影响。 */
function hideBrokenImage(e: Event): void {
  const el = e.target as HTMLImageElement | null
  if (el) el.style.display = 'none'
}

/** 分享专属视图:链接 / 状态标 / 访问下载统计 / 有效期。 */
type ShareTone = 'neutral' | 'ok' | 'warn' | 'urgent' | 'info'
const shareMeta = computed(() => props.aggRow?.share || null)
const shareFullUrl = computed(() => {
  const u = props.aggRow?.url || ''
  if (!u) return ''
  return typeof location === 'undefined' ? u : `${location.origin}${u}`
})
function shareToneOf(c: string): ShareTone {
  if (c === '已失效' || c === '已停用') return 'urgent'
  if (c === '禁下载') return 'warn'
  if (c === '口令' || c === '一次性') return 'info'
  return 'ok'
}
function shareIconOf(tone: ShareTone): string {
  return tone === 'ok' ? 'check' : tone === 'info' ? 'key' : tone === 'urgent' ? 'alert' : 'info'
}
const shareRemaining = computed(() => {
  const s = shareMeta.value
  if (!s) return '—'
  return s.remaining < 0 ? '不限' : `${s.remaining} 次`
})
</script>

<template>
  <aside class="dpanel" :data-testid="testId" aria-label="详情">
    <div class="dpanel__hd">
      <span class="dpanel__hd-t"><LnIcon name="info" :size="15" />详情</span>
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
          @error="previewFailed = true" loading="lazy" decoding="async"
        >
        <LnIcon v-else :name="fileIcon(typeRow.name, false)" :size="40" />
      </div>
      <div class="dpanel__name2" :title="typeRow.name">{{ typeRow.name }}</div>
      <dl class="dpanel__card">
        <div><dt>类型</dt><dd>{{ fileTypeLabel(typeRow.name) }}</dd></div>
        <div><dt>大小</dt><dd>{{ fmtSize(typeRow.size) }}</dd></div>
        <div><dt>修改</dt><dd>{{ fmtTime(typeRow.modTime) }}</dd></div>
        <div><dt>存储库</dt><dd :title="typeRow.libName">{{ typeRow.libName }}</dd></div>
        <div><dt>位置</dt><dd class="dpanel__path" :title="typeRow.dir">{{ typeRow.dir }}</dd></div>
      </dl>
      <div class="dpanel__grid">
        <LnBtn variant="primary" size="sm" icon="play" block @click="emit('open')">打开</LnBtn>
        <LnBtn size="sm" icon="folder" title="跳到该文件所在的存储库目录" data-testid="detail-reveal" block @click="emit('revealType')">定位</LnBtn>
      </div>
    </template>

    <!-- 当前目录里的条目 -->
    <template v-else-if="tag === 'entry' && entry">
      <div class="dpanel__prevwrap">
        <component
          :is="entryPreviewable ? 'button' : 'div'"
          class="dpanel__prev"
          :class="{ 'dpanel__prev--dir': entry.isDir, 'dpanel__prev--video': entryIsVideo, 'dpanel__prev--btn': entryPreviewable }"
          :type="entryPreviewable ? 'button' : undefined"
          :title="entryPreviewable ? '点击打开' : undefined"
          @click="entryPreviewable && emit('open')"
        >
          <template v-if="entry.isDir">
            <span class="dpanel__foldertile"><LnIcon name="folder" :size="40" /></span>
          </template>
          <template v-else-if="props.previewUrl && !previewFailed">
            <img
              class="dpanel__prev-img"
              :src="props.previewUrl"
              :alt="entry.name"
              data-testid="detail-preview"
              @error="previewFailed = true" loading="lazy" decoding="async"
            >
            <span v-if="entryIsVideo" class="dpanel__play"><LnIcon name="play" :size="22" /></span>
          </template>
          <template v-else-if="entryIsVideo">
            <span class="dpanel__play"><LnIcon name="play" :size="22" /></span>
          </template>
          <LnIcon v-else :name="fileIcon(entry.name, false)" :size="40" />
        </component>
      </div>
      <div class="dpanel__name2" :title="entry.name">{{ entry.name }}</div>
      <dl class="dpanel__card">
        <div><dt>类型</dt><dd>{{ entry.isDir ? '文件夹' : fileTypeLabel(entry.name) }}</dd></div>
        <div v-if="entry.isDir"><dt>包含</dt><dd>{{ dirCount == null ? '—' : `${fmtInt(dirCount)} 项` }}</dd></div>
        <div v-else><dt>大小</dt><dd>{{ fmtSize(entry.size) }}</dd></div>
        <div><dt>修改</dt><dd>{{ fmtTime(entry.modTime) }}</dd></div>
        <div><dt>位置</dt><dd class="dpanel__path" :title="dirPath">{{ dirPath }}</dd></div>
        <div v-if="!entry.isDir"><dt>媒体库</dt><dd>{{ hidden ? '已隐藏' : '展示' }}</dd></div>
      </dl>
      <div class="dpanel__chips">
        <button v-if="!entry.isDir" class="dpanel__chip" type="button" @click="emit('action', 'download')"><LnIcon name="download" :size="13" />下载</button>
        <button class="dpanel__chip" type="button" @click="emit('action', 'share')"><LnIcon name="link" :size="13" />分享</button>
        <button class="dpanel__chip" :class="{ 'dpanel__chip--on': favorite }" type="button" @click="emit('action', 'fav')">
          <LnIcon :name="favorite ? 'star-fill' : 'star'" :size="13" />{{ favorite ? '已收藏' : '收藏' }}
        </button>
      </div>
      <div class="dpanel__grid">
        <LnBtn variant="primary" size="sm" :icon="entry.isDir ? 'folder' : 'play'" block @click="emit('open')">打开</LnBtn>
        <LnBtn v-if="!readonly" size="sm" icon="edit" block @click="emit('action', 'rename')">重命名</LnBtn>
        <LnBtn v-if="!readonly" size="sm" icon="move" block @click="emit('action', 'move')">移动到</LnBtn>
        <LnBtn v-if="!readonly" size="sm" icon="copy" block @click="emit('action', 'copy')">复制到</LnBtn>
        <LnBtn size="sm" icon="archive" block @click="emit('action', 'zip')">{{ entry.isDir ? '打包下载' : 'Zip 下载' }}</LnBtn>
        <LnBtn v-if="!readonly" variant="danger" size="sm" icon="trash" block @click="emit('action', 'delete')">删除</LnBtn>
      </div>
    </template>

    <!-- 二级聚合范围(收藏 / 合集 / 分享 / 回收站)的一行 -->
    <template v-else-if="tag === 'agg' && aggRow">
      <div class="dpanel__prevwrap">
        <div
          class="dpanel__prev"
          :class="[
            shareMeta
              ? 'dpanel__prev--share'
              : aggCoversShown.length
                ? `dpanel__prev--collage dpanel__prev--n${aggCoversShown.length}`
                : { 'dpanel__prev--dir': aggRow.isDir },
          ]"
        >
          <!-- 分享详情预览:渐变底色 + 链接瓦片 + 左上状态标,不加载任意缩略图 -->
          <template v-if="shareMeta">
            <span class="dpanel__foldertile dpanel__foldertile--share">
              <LnIcon :name="aggRow.isDir ? 'folder' : 'link'" :size="34" />
            </span>
            <span class="dpanel__sharetags">
              <AggStatusTag
                v-for="c in (aggRow.chips || []).slice(0, 2)"
                :key="c"
                :label="c"
                :tone="shareToneOf(c)"
                :icon="shareIconOf(shareToneOf(c))"
              />
            </span>
            <span class="dpanel__shareurl" :title="aggRow.url">{{ aggRow.url || '/s/' }}</span>
          </template>
          <template v-else-if="aggCoversShown.length">
            <img
              v-for="(u, i) in aggCoversShown"
              :key="`${u}-${i}`"
              class="dpanel__prev-img dpanel__prev-tile"
              :src="u"
              :alt="`${aggRow.name} 封面 ${i + 1}`"
              loading="lazy"
              decoding="async"
              @error="hideBrokenImage"
            >
          </template>
          <span v-else-if="aggRow.isDir" class="dpanel__foldertile">
            <LnIcon :name="aggRow.collection ? 'film' : 'folder'" :size="40" />
          </span>
          <LnIcon v-else :name="fileIcon(aggRow.name, false)" :size="40" />
        </div>
      </div>
      <div class="dpanel__name2" :title="aggRow.name">{{ aggRow.name }}</div>

      <!-- 分享专属:分享链接 + 状态 chips + 三格统计 -->
      <template v-if="shareMeta">
        <div v-if="shareFullUrl" class="dpanel__sharelink">
          <span class="dpanel__sharelink-t" :title="shareFullUrl">{{ shareFullUrl }}</span>
          <button class="dpanel__sharelink-btn" type="button" title="复制链接" aria-label="复制链接" data-testid="detail-share-copy" @click="emit('aggAction', 'copy')">
            <LnIcon name="copy" :size="14" />
          </button>
        </div>
        <div class="dpanel__sharechips">
          <AggStatusTag
            v-for="c in aggRow.chips || []"
            :key="c"
            :label="c"
            :tone="shareToneOf(c)"
            :icon="shareIconOf(shareToneOf(c))"
          />
        </div>
        <div class="dpanel__sharestats" data-testid="detail-share-stats">
          <div class="dpanel__sharestat">
            <b>{{ shareMeta.visits }}</b>
            <span>访问</span>
          </div>
          <div class="dpanel__sharestat">
            <b>{{ shareMeta.downloads }}</b>
            <span>下载</span>
          </div>
          <div class="dpanel__sharestat">
            <b>{{ shareRemaining }}</b>
            <span>剩余下载</span>
          </div>
        </div>
      </template>

      <dl class="dpanel__card">
        <template v-if="shareMeta">
          <div><dt>类型</dt><dd>{{ shareMeta.isDir ? '文件夹分享' : `文件分享 · ${fileTypeLabel(aggRow.name)}` }}</dd></div>
          <div v-if="shareMeta.brandTitle"><dt>品牌</dt><dd class="dpanel__path">{{ shareMeta.brandTitle }}</dd></div>
          <div v-if="shareMeta.coverVPath"><dt>封面</dt><dd class="dpanel__path" :title="shareMeta.coverVPath">{{ shareMeta.coverVPath }}</dd></div>
          <div><dt>有效期</dt><dd>{{ shareMeta.expiresAt ? fmtTime(shareMeta.expiresAt) : '长期有效' }}</dd></div>
          <div v-if="shareMeta.allowDownload && shareMeta.maxDownloads > 0">
            <dt>下载上限</dt><dd>{{ shareMeta.maxDownloads }} 次</dd>
          </div>
          <div v-if="shareMeta.oneTime"><dt>单次链接</dt><dd>下载 1 次后失效</dd></div>
          <div v-if="shareMeta.vpath"><dt>来源路径</dt><dd class="dpanel__path" :title="shareMeta.vpath">{{ shareMeta.vpath }}</dd></div>
          <div v-if="aggRow.libName"><dt>存储库</dt><dd>{{ aggRow.libName }}</dd></div>
          <div v-if="aggRow.time"><dt>创建于</dt><dd>{{ fmtTime(aggRow.time) }}</dd></div>
        </template>
        <template v-else>
          <div>
            <dt>类型</dt>
            <dd>{{ aggRow.favFolder ? '收藏夹' : aggRow.collection ? '合集' : aggRow.isDir ? '文件夹' : fileTypeLabel(aggRow.name) }}</dd>
          </div>
          <div v-if="aggRow.favFolder || aggRow.collection"><dt>包含</dt><dd>{{ fmtInt(aggRow.count ?? 0) }} 项内容</dd></div>
          <div v-if="aggRow.collection && aggRow.missingCount"><dt>失效</dt><dd>{{ fmtInt(aggRow.missingCount) }} 项</dd></div>
          <div v-if="!aggRow.favFolder && !aggRow.collection && aggRow.size"><dt>大小</dt><dd>{{ fmtSize(aggRow.size) }}</dd></div>
          <div v-if="aggRow.libName"><dt>存储库</dt><dd>{{ aggRow.libName }}</dd></div>
          <div v-if="aggRow.path"><dt>路径</dt><dd class="dpanel__path" :title="aggRow.path">{{ aggRow.path }}</dd></div>
          <div v-if="aggRow.time"><dt>{{ aggRow.favFolder || aggRow.collection ? '更新' : '时间' }}</dt><dd>{{ fmtTime(aggRow.time) }}</dd></div>
        </template>
      </dl>
      <div class="dpanel__grid">
        <LnBtn
          v-if="aggOpenLabel"
          variant="primary"
          size="sm"
          :icon="shareMeta ? 'globe' : undefined"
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

    <!-- 未选中:居中说明 + 范围/位置/操作信息卡 + 新建/上传 -->
    <template v-else-if="!tag">
      <div class="dpanel__idle">
        <div class="dpanel__idle-ic"><LnIcon name="info" :size="22" /></div>
        <div class="dpanel__idle-h">未选择文件</div>
        <p class="dpanel__idle-tip">在左侧选中条目后，这里会显示预览、元信息与操作。</p>
        <dl class="dpanel__card dpanel__card--idle" data-testid="detail-idle-stats">
          <div><dt>范围</dt><dd :title="idleSummary.label">{{ idleSummary.label }}</dd></div>
          <div><dt>位置</dt><dd class="dpanel__path" :title="idleSummary.where">{{ idleSummary.where }}</dd></div>
          <div><dt>操作</dt><dd>{{ idleHint }}</dd></div>
        </dl>
        <div v-if="showIdleActions" class="dpanel__idle-acts">
          <LnBtn size="sm" icon="folder-plus" block @click="emit('mkdir')">新建</LnBtn>
          <LnBtn v-if="!readonly" variant="primary" size="sm" icon="upload" block @click="emit('upload')">上传</LnBtn>
        </div>
      </div>
    </template>

    <!-- 存储库 -->
    <template v-else-if="tag === 'lib' && lib">
      <div class="dpanel__prevwrap">
        <div class="dpanel__prev dpanel__prev--dir"><span class="dpanel__foldertile"><LnIcon name="drive" :size="40" /></span></div>
      </div>
      <div class="dpanel__name2" :title="lib.name">{{ lib.name }}</div>
      <dl class="dpanel__card">
        <div><dt>路径</dt><dd :title="lib.path">{{ lib.path }}</dd></div>
        <div><dt>容量</dt><dd>{{ fmtSize((lib.totalMB || 0) * 1024 * 1024) }}</dd></div>
        <div><dt>已用</dt><dd>{{ fmtSize(Math.max(0, (lib.totalMB || 0) - (lib.freeMB || 0)) * 1024 * 1024) }}</dd></div>
        <div><dt>可用</dt><dd>{{ fmtSize((lib.freeMB || 0) * 1024 * 1024) }}</dd></div>
        <div><dt>文件</dt><dd>{{ fmtInt(lib.files || 0) }} 个</dd></div>
        <div><dt>属性</dt><dd>{{ lib.offline ? '离线' : lib.readOnly ? '只读' : '可读写' }}</dd></div>
      </dl>
      <div class="dpanel__grid">
        <LnBtn variant="primary" size="sm" icon="folder" block @click="emit('enterLib')">进入此库</LnBtn>
      </div>
    </template>
  </aside>
</template>

<style scoped>
/* 所有范围共用标题、预览、信息卡与操作骨架。 */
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
  padding: 0 var(--sp-4);
}
.dpanel__hd-t {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.dpanel__hd-t .ln-ic { color: var(--l-text-dim); }
.dpanel__x {
  display: grid;
  place-items: center;
  width: var(--icon-hit-sm);
  height: var(--icon-hit-sm);
  border: 0;
  border-radius: var(--radius-sm);
  background: transparent;
  color: var(--l-text-dim);
  cursor: pointer;
}
.dpanel__x:hover { background: var(--l-surface-high); color: var(--l-text); }

.dpanel__prevwrap { padding: 0 var(--sp-4); }
.dpanel__prev {
  position: relative;
  display: grid;
  place-items: center;
  width: 100%;
  aspect-ratio: 16 / 10;
  overflow: hidden;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.dpanel__prev--btn { padding: 0; cursor: pointer; transition: border-color var(--dur-fast) var(--ease); }
.dpanel__prev--btn:hover { border-color: var(--l-outline); border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline)); }
.dpanel__prev--video { background: var(--l-surface-high); background: color-mix(in srgb, #000 14%, var(--l-surface-high)); }
.dpanel__prev-img { display: block; width: 100%; height: 100%; min-width: 0; min-height: 0; object-fit: cover; }
/* 合集详情封面:1 张铺满 / 2 张并排 / 3 张首图占左列两行 / 4 张 2×2,与列表卡片一致。 */
.dpanel__prev--collage { gap: 1px; place-items: stretch; }
.dpanel__prev--n1 { grid-template-columns: 1fr; grid-template-rows: 1fr; }
.dpanel__prev--n2 { grid-template-columns: repeat(2, minmax(0, 1fr)); grid-template-rows: 1fr; }
.dpanel__prev--n3 { grid-template-columns: 1.3fr 1fr; grid-template-rows: repeat(2, minmax(0, 1fr)); }
.dpanel__prev--n3 .dpanel__prev-tile:first-child { grid-row: span 2; }
.dpanel__prev--n4 { grid-template-columns: repeat(2, minmax(0, 1fr)); grid-template-rows: repeat(2, minmax(0, 1fr)); }
.dpanel__prev--dir,
.dpanel__prev--lib {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 14%, var(--l-surface)), var(--l-surface-high));
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 18%, var(--l-outline));
}
.dpanel__foldertile {
  display: grid;
  place-items: center;
  width: 64px;
  height: 64px;
  border-radius: var(--radius-lg);
  background: var(--l-primary);
  background: var(--l-primary);  background: linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 72%, #fff), var(--l-primary));
  color: var(--l-on-primary);
  box-shadow: var(--sh-2);
}
/* 分享详情:渐变预览 + 链接瓦片 + 状态标 + 链接框 + 三格统计 */
.dpanel__prev--share {
  background: var(--l-surface-high);
  background: var(--l-primary);  background: linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 18%, var(--l-surface)), var(--l-surface-high));
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 24%, var(--l-outline));
}
.dpanel__foldertile--share {
  background: var(--l-primary);
  background: var(--l-primary);  background: linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 78%, #fff), var(--l-primary));
}
.dpanel__sharetags {
  position: absolute; top: 8px; left: 8px; z-index: 1;
  display: flex; flex-wrap: wrap; gap: 4px; max-width: calc(100% - 16px);
}
.dpanel__shareurl {
  position: absolute; left: 10px; right: 10px; bottom: 8px;
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap; text-align: center;
  color: var(--l-text-dim); font-size: var(--fs-caption);
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.dpanel__sharelink {
  display: flex; align-items: center; gap: 6px; min-width: 0;
  margin: 0 var(--sp-4) var(--sp-3); padding: 4px 6px 4px 10px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 6%, var(--l-surface-high));
}
.dpanel__sharelink-t {
  flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  color: var(--l-primary); font-size: var(--fs-caption); font-weight: 500;
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
}
.dpanel__sharelink-btn {
  display: grid; place-items: center; flex: none; width: var(--icon-hit-sm); height: var(--icon-hit-sm);
  padding: 0; border: 0; border-radius: var(--radius-sm); background: transparent;
  color: var(--l-text-dim); cursor: pointer;
  transition: color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.dpanel__sharelink-btn:hover { color: var(--l-primary); background: var(--l-surface); }
.dpanel__sharechips { display: flex; flex-wrap: wrap; gap: 4px; margin: 0 var(--sp-4) var(--sp-3); }
.dpanel__sharestats {
  display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: var(--sp-2);
  margin: 0 var(--sp-4) var(--sp-3);
}
.dpanel__sharestat {
  display: flex; flex-direction: column; gap: 1px; min-width: 0;
  padding: 8px 10px; border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md); background: var(--l-surface);
}
.dpanel__sharestat b {
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  color: var(--l-text); font-size: var(--fs-lg); font-weight: 700; line-height: 1.25;
  font-variant-numeric: tabular-nums;
}
.dpanel__sharestat span { color: var(--l-text-dim); font-size: var(--fs-xs); }
.dpanel__play {
  position: absolute;
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: var(--radius-pill);
  background: var(--l-ink);
  background: transparent;  background: color-mix(in srgb, #000 52%, transparent);
  color: #fff;
  box-shadow: var(--sh-ink-panel);
  padding-left: 2px;
}
.dpanel__name2 {
  padding: var(--sp-3) var(--sp-4) var(--sp-3);
  color: var(--l-text);
  font-size: var(--fs-lg);
  font-weight: 700;
  line-height: 1.35;
  word-break: break-word;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

/* 描边信息卡:虚线分隔,值右对齐加粗 */
.dpanel__card {
  margin: 0 var(--sp-4);
  padding: var(--sp-1) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
}
.dpanel__card > div {
  display: flex;
  justify-content: space-between;
  align-items: baseline;
  gap: var(--sp-3);
  padding: 8px 2px;
  border-bottom: var(--stroke) dashed var(--l-outline);
  font-size: var(--fs-sm);
}
.dpanel__card > div:last-child { border-bottom: 0; }
.dpanel__card dt { color: var(--l-text-dim); flex: none; }
.dpanel__card dd {
  margin: 0;
  color: var(--l-text);
  font-weight: 600;
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-align: right;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dpanel__path { font-size: var(--fs-caption); }

.dpanel__chips { display: flex; flex-wrap: wrap; gap: 6px; padding: var(--sp-3) var(--sp-4) 0; }
.dpanel__chip {
  display: inline-flex; align-items: center; gap: 5px; height: 26px; padding: 0 10px;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  background: var(--l-surface); color: var(--l-text-dim); font-size: var(--fs-caption); cursor: pointer;
  transition: color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.dpanel__chip:hover {
  color: var(--l-primary);
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline));
}
.dpanel__chip--on {
  color: var(--l-primary);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 10%, transparent);
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 40%, var(--l-outline));
}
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
.dpanel__grid > :only-child { grid-column: 1 / -1; }

/* 详情空态(常驻右栏):居中,参考图空态 */
.dpanel__idle {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: var(--sp-2);
  padding: var(--sp-6) var(--sp-4) var(--sp-4);
  color: var(--l-text-dim);
  flex: 1;
}
.dpanel__idle-ic {
  align-self: center;
  width: 56px;
  height: 56px;
  margin-bottom: var(--sp-1);
  border-radius: var(--radius-lg);
  display: grid;
  place-items: center;
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 9%, var(--l-surface-high));
  color: var(--l-primary);
}
.dpanel__idle-h {
  font-size: var(--fs-lg);
  font-weight: 700;
  color: var(--l-text);
  text-align: center;
}
.dpanel__idle-tip {
  padding: 0 var(--sp-2);
  font-size: var(--fs-caption);
  line-height: 1.7;
  color: var(--l-text-dim);
  text-align: center;
}
.dpanel__card--idle { margin-top: var(--sp-2); }
.dpanel__idle-acts {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: var(--sp-2);
  margin-top: var(--sp-2);
}
@media (max-width: 900px) {
  /* 触控目标不小于 44px */
  .dpanel__chip { min-height: var(--touch-target); }
}
</style>