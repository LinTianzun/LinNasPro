<script setup lang="ts">
// 上传收集箱:管理端总览(统计 / 卡片网格 / 收件与审核 / 编辑 / 详情 / 二维码)。
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnErrorState from '@/components/ui/LnErrorState.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import InboxCard from './InboxCard.vue'
import InboxEditModal, { type InboxFormPayload } from './InboxEditModal.vue'
import InboxReviewPanel from './InboxReviewPanel.vue'
import InboxDetailModal from './InboxDetailModal.vue'
import {
  archiveInbox,
  createInbox,
  deleteInbox,
  discardInbox,
  inboxDownloadUrl,
  inboxQrUrl,
  listInboxes,
  restoreInbox,
  updateInbox,
  type InboxItem,
  type InboxUpdateInput,
} from '@/api/modules/inbox'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { fmtSize } from '@/lib/format'
import { buildReviewRows, expiryText, isExpiredAt, type ReviewRow } from './inboxUi'

const router = useRouter()
const app = useAppStore()
const items = ref<InboxItem[]>([])
const loading = ref(false)
const busy = ref(false)
const loadError = ref('')
const nowMs = ref(Date.now())
let clock: number | undefined

const rows = computed(() => buildReviewRows(items.value))
const totalPending = computed(() => rows.value.filter((r) => r.status === 'pending').length)
const totalPendingBytes = computed(() =>
  items.value.reduce((a, it) => a + (it.pendingBytes || 0), 0),
)
const archivedCount = computed(() => rows.value.filter((r) => r.status === 'archived').length)
const rejectedCount = computed(() => rows.value.filter((r) => r.status === 'rejected').length)
const activeCount = computed(() => items.value.filter((it) => !it.disabled && !isExpiredAt(it.expiresAt, nowMs.value)).length)
const inactiveCount = computed(() => items.value.length - activeCount.value)
const totalReceived = computed(() => items.value.reduce((a, it) => a + (it.received || 0), 0))

const filterInboxId = ref('')
const filterInbox = computed(() => items.value.find((it) => it.id === filterInboxId.value) ?? null)

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const r = await listInboxes()
    items.value = r.items ?? []
    if (filterInboxId.value && !items.value.some((it) => it.id === filterInboxId.value)) filterInboxId.value = ''
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取收集箱失败'
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void load()
  clock = window.setInterval(() => { nowMs.value = Date.now() }, 30000)
})
onBeforeUnmount(() => { if (clock) window.clearInterval(clock) })

function fullUrl(it: InboxItem): string {
  return `${location.origin}/c/${it.id}`
}
async function copyText(text: string, okMsg: string): Promise<void> {
  try {
    await navigator.clipboard.writeText(text)
    toast(okMsg, 'ok')
  } catch {
    toast(`复制失败，请手动复制：${text}`, 'err')
  }
}
function copyLink(it: InboxItem): void { void copyText(fullUrl(it), '收集链接已复制') }
function targetLabelOf(it: { targetVpath?: string; targetName?: string }): string {
  const vp = it.targetVpath || ''
  const m = /^\/(lib\d+)(\/.*)?$/.exec(vp)
  if (!m) return it.targetName || vp || '—'
  const lib = app.enabledLibs.find((l) => l.id === m[1])
  const name = lib?.name ?? m[1]
  const rest = (m[2] || '').replace(/^\/+/, '')
  return rest ? `${name} / ${rest}` : name
}

// ---------- 创建 / 编辑 ----------
const editOpen = ref(false)
const editMode = ref<'create' | 'edit'>('create')
const editItem = ref<InboxItem | null>(null)
const pickOpen = ref(false)
const pickFor = ref<'create' | 'edit'>('create')
const targetVpath = ref('')
const targetLabel = ref('')

function beginCreate(): void {
  editMode.value = 'create'
  editItem.value = null
  pickFor.value = 'create'
  targetVpath.value = ''
  targetLabel.value = ''
  pickOpen.value = true
}
function beginEdit(it: InboxItem): void {
  editMode.value = 'edit'
  editItem.value = it
  targetVpath.value = it.targetVpath
  targetLabel.value = targetLabelOf(it)
  editOpen.value = true
}
function pickTarget(): void {
  pickFor.value = editMode.value === 'edit' ? 'edit' : 'create'
  pickOpen.value = true
}
function onPicked(dest: string): void {
  pickOpen.value = false
  targetVpath.value = dest
  targetLabel.value = targetLabelOf({ targetVpath: dest })
  if (pickFor.value === 'create') {
    editOpen.value = true
  }
}

async function onSubmitForm(p: InboxFormPayload): Promise<void> {
  if (busy.value) return
  busy.value = true
  try {
    if (editMode.value === 'edit' && editItem.value) {
      const payload: InboxUpdateInput = {
        id: editItem.value.id,
        name: p.name || undefined,
        description: p.description,
        targetVpath: p.targetVpath,
        expiresHours: p.expiresHours,
        maxFiles: p.maxFiles,
        maxFileMb: p.maxFileMb,
        allowedExts: p.allowedExts,
        password: p.password || undefined,
        clearPassword: p.clearPassword,
        autoApprove: p.autoApprove,
        disabled: p.disabled,
      }
      await updateInbox(payload)
      toast('收集箱已更新', 'ok')
      editOpen.value = false
      await load()
    } else {
      const r = await createInbox({
        name: p.name || undefined,
        description: p.description || undefined,
        targetVpath: p.targetVpath,
        expiresHours: p.expiresHours,
        maxFiles: p.maxFiles,
        maxFileMb: p.maxFileMb,
        allowedExts: p.allowedExts,
        password: p.password || undefined,
        autoApprove: p.autoApprove,
      })
      editOpen.value = false
      await load()
      const created = items.value.find((it) => it.id === r.id)
      void copyText(`${location.origin}${r.url}`, '收集箱已创建，链接已复制')
      if (created) openQr(created)
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    busy.value = false
  }
}

async function removeInbox(it: InboxItem): Promise<void> {
  if (!await askConfirm(`删除收集箱「${it.name}」？待审核文件会一并删除，链接立即失效。`)) return
  busy.value = true
  try {
    await deleteInbox(it.id)
    toast('收集箱已删除', 'ok')
    if (filterInboxId.value === it.id) filterInboxId.value = ''
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  } finally {
    busy.value = false
  }
}

// ---------- 二维码 ----------
const qrOpen = ref(false)
const qrItem = ref<InboxItem | null>(null)
function openQr(it: InboxItem): void {
  qrItem.value = it
  qrOpen.value = true
}
const qrUrl = computed(() => (qrItem.value ? inboxQrUrl(qrItem.value.id, 360) : ''))
const qrLink = computed(() => (qrItem.value ? fullUrl(qrItem.value) : ''))
function openQrPage(): void {
  if (qrLink.value) window.open(qrLink.value, '_blank', 'noopener')
}

// ---------- 审核动作 ----------
const detailOpen = ref(false)
const detailRow = ref<ReviewRow | null>(null)
function openDetail(r: ReviewRow): void {
  detailRow.value = r
  detailOpen.value = true
}

async function archiveRows(targets: ReviewRow[]): Promise<void> {
  const pending = targets.filter((r) => r.status === 'pending')
  if (!pending.length || busy.value) return
  busy.value = true
  let moved = 0
  let failed = 0
  let threw = false
  try {
    const byInbox = new Map<string, string[]>()
    for (const r of pending) {
      const list = byInbox.get(r.inboxId) ?? []
      list.push(r.name)
      byInbox.set(r.inboxId, list)
    }
    for (const [inboxId, names] of byInbox) {
      try {
        const res = await archiveInbox(inboxId, names)
        moved += res.moved || 0
        failed += res.errors?.length ?? 0
      } catch (e) {
        threw = true
        failed += names.length
        toast(e instanceof Error ? e.message : '入库失败', 'err')
      }
    }
    if (moved > 0) toast(`已入库 ${moved} 个文件${failed ? `，${failed} 个失败` : ''}`, failed ? 'err' : 'ok')
    // 服务端返回 errors 而不是抛错时也要给出反馈，避免「点了入库但什么都没发生」。
    else if (failed > 0 && !threw) toast(`入库失败：${failed} 个文件未能归档，请检查目标目录权限或磁盘空间`, 'err')
    await load()
    if (detailOpen.value) refreshDetail()
  } finally {
    busy.value = false
  }
}

async function discardRows(targets: ReviewRow[]): Promise<void> {
  const pending = targets.filter((r) => r.status === 'pending')
  if (!pending.length || busy.value) return
  if (!await askConfirm(`拒绝 ${pending.length} 个文件？文件将从待审核区删除，此操作不可恢复。`)) return
  busy.value = true
  let removed = 0
  try {
    const byInbox = new Map<string, string[]>()
    for (const r of pending) {
      const list = byInbox.get(r.inboxId) ?? []
      list.push(r.name)
      byInbox.set(r.inboxId, list)
    }
    for (const [inboxId, names] of byInbox) {
      try {
        const res = await discardInbox(inboxId, names)
        removed += res.removed || 0
      } catch (e) {
        toast(e instanceof Error ? e.message : '拒绝失败', 'err')
      }
    }
    if (removed > 0) toast(`已拒绝 ${removed} 个文件`, 'ok')
    await load()
    if (detailOpen.value) refreshDetail()
  } finally {
    busy.value = false
  }
}

async function restoreRow(r: ReviewRow): Promise<void> {
  if (!r.recordId || busy.value) return
  busy.value = true
  try {
    await restoreInbox(r.inboxId, r.recordId)
    toast('已撤销入库，文件已回到待审核区', 'ok')
    await load()
    if (detailOpen.value && detailRow.value && detailRow.value.key === r.key) {
      const found = rows.value.find((x) => x.inboxId === r.inboxId && x.name === r.name && x.status === 'pending') ?? null
      detailRow.value = found
      if (!found) detailOpen.value = false
    }
  } catch (e) {
    toast(e instanceof Error ? e.message : '撤销失败', 'err')
  } finally {
    busy.value = false
  }
}

function refreshDetail(): void {
  const cur = detailRow.value
  if (!cur) return
  if (cur.status === 'pending') {
    const found = rows.value.find((x) => x.inboxId === cur.inboxId && x.name === cur.name && x.status === 'pending')
    detailRow.value = found ?? null
    if (!found) detailOpen.value = false
  } else if (cur.recordId) {
    detailRow.value = rows.value.find((x) => x.inboxId === cur.inboxId && x.recordId === cur.recordId) ?? cur
  }
}

function downloadRow(r: ReviewRow): void {
  const url = r.status === 'pending' || !r.recordId
    ? inboxDownloadUrl(r.inboxId, { name: r.name })
    : inboxDownloadUrl(r.inboxId, { record: r.recordId })
  window.open(url, '_blank', 'noopener')
}

function locateRow(r: ReviewRow): void {
  const vp = r.storedVpath || ''
  const m = /^\/(lib\d+)(\/.*)?$/.exec(vp)
  if (!m) {
    toast('无法定位：缺少入库路径', 'err')
    return
  }
  const rest = m[2] || ''
  const idx = rest.lastIndexOf('/')
  const dir = idx > 0 ? m[1] + rest.slice(0, idx) : '/' + m[1]
  void router.push({ path: '/browse', query: { lib: m[1], path: dir } })
}

const filterTargetLabel = computed(() => (filterInbox.value ? targetLabelOf(filterInbox.value) : ''))
</script>

<template>
  <div class="pg ibpage">
    <LnPageHead :crumb="[{ label: '安全' }, { label: '上传收集箱' }]" title="上传收集箱">
      <template #meta>
        <span class="ibpage__sub">生成免登录上传链接，访客通过网页或 Android 提交文件，经审核后归档到指定目录</span>
      </template>
      <template #actions>
        <LnBtn variant="tonal" size="sm" icon="refresh" :loading="loading" @click="load">刷新</LnBtn>
        <LnBtn variant="primary" size="sm" icon="plus" @click="beginCreate">新建收集箱</LnBtn>
      </template>
    </LnPageHead>

    <div v-if="loading && items.length === 0" class="ibpage__loading"><LnSpinner /></div>

    <LnErrorState
      v-else-if="loadError && items.length === 0"
      title="收集箱没加载出来"
      :hint="loadError"
      :busy="loading"
      data-testid="inbox-error"
      @retry="load"
    />

    <template v-else>
      <div v-if="loadError && items.length > 0" class="ibpage__inline-err" role="alert" data-testid="inbox-inline-error">
        <LnIcon name="alert" :size="14" />
        <span>{{ loadError }}</span>
        <LnBtn size="sm" variant="ghost" @click="load">重试</LnBtn>
      </div>

      <!-- 四个统计卡 -->
      <div class="ibstats">
        <div class="ibstat">
          <span class="ibstat__ic ibstat__ic--p"><LnIcon name="upload" :size="17" /></span>
          <div class="ibstat__tx">
            <span class="ibstat__label">收集箱总数</span>
            <b class="ibstat__num">{{ items.length }}</b>
            <small class="ibstat__sub">正在收集 {{ activeCount }} 个</small>
          </div>
        </div>
        <div class="ibstat">
          <span class="ibstat__ic ibstat__ic--g"><LnIcon name="check" :size="17" /></span>
          <div class="ibstat__tx">
            <span class="ibstat__label">正在收集中</span>
            <b class="ibstat__num">{{ activeCount }}</b>
            <small class="ibstat__sub">{{ inactiveCount > 0 ? `已停用 / 过期 ${inactiveCount} 个` : '全部处于收集状态' }}</small>
          </div>
        </div>
        <div class="ibstat" :class="{ hot: totalPending > 0 }">
          <span class="ibstat__ic ibstat__ic--a"><LnIcon name="inbox" :size="17" /></span>
          <div class="ibstat__tx">
            <span class="ibstat__label">待审核文件</span>
            <b class="ibstat__num">{{ totalPending }}</b>
            <small class="ibstat__sub">共 {{ fmtSize(totalPendingBytes) }} · {{ totalPending > 0 ? '优先处理' : '暂无待审核' }}</small>
          </div>
        </div>
        <div class="ibstat">
          <span class="ibstat__ic ibstat__ic--b"><LnIcon name="archive" :size="17" /></span>
          <div class="ibstat__tx">
            <span class="ibstat__label">已入库</span>
            <b class="ibstat__num">{{ archivedCount }}</b>
            <small class="ibstat__sub">累计收件 {{ totalReceived }} 个{{ rejectedCount ? ` · 已拒绝 ${rejectedCount} 个` : '' }}</small>
          </div>
        </div>
      </div>

      <!-- 空态 -->
      <div v-if="items.length === 0" class="pgcard">
        <LnEmptyState
          icon="upload"
          title="还没有上传收集箱"
          hint="创建一个只允许上传、不允许浏览的收集链接；对方上传后由你审核再归档到指定目录。"
        >
          <LnBtn variant="primary" size="sm" icon="plus" data-testid="inbox-empty-create" @click="beginCreate">
            新建收集箱
          </LnBtn>
        </LnEmptyState>
      </div>

      <!-- 卡片网格 + 新建卡片 -->
      <div v-else class="ibgrid">
        <InboxCard
          v-for="it in items"
          :key="it.id"
          :item="it"
          :target="targetLabelOf(it)"
          :now-ms="nowMs"
          :active="filterInboxId === it.id"
          @filter="filterInboxId = filterInboxId === it.id ? '' : it.id"
          @copy="copyLink(it)"
          @edit="beginEdit(it)"
          @qr="openQr(it)"
          @remove="removeInbox(it)"
        />
        <div
          class="ibadd"
          role="button"
          tabindex="0"
          @click="beginCreate"
          @keydown.enter.prevent="beginCreate"
        >
          <span class="ibadd__ic"><LnIcon name="plus" :size="20" /></span>
          <b>新建收集箱</b>
          <small>活动征集 · 作业提交 · 婚礼照片</small>
        </div>
      </div>

      <!-- 收件与审核 -->
      <InboxReviewPanel
        v-if="items.length > 0"
        :rows="rows"
        :filter-inbox-id="filterInboxId"
        :filter-inbox-name="filterInbox?.name || ''"
        :busy="busy"
        @clear-filter="filterInboxId = ''"
        @archive="archiveRows"
        @discard="discardRows"
        @archive-row="archiveRows([$event])"
        @discard-row="discardRows([$event])"
        @restore="restoreRow"
        @preview="openDetail"
        @locate="locateRow"
      />
      <p v-if="items.length > 0" class="ibpage__foot">
        小提示：点击卡片可只看该收集箱的收件；图片 / 视频 / 音频可直接在详情里查看与下载。
      </p>
    </template>

    <InboxEditModal
      v-model:open="editOpen"
      :mode="editMode"
      :item="editItem"
      :target-vpath="targetVpath"
      :target-label="targetLabel"
      :busy="busy"
      @pick-target="pickTarget"
      @submit="onSubmitForm"
    />

    <!-- 必须渲染在编辑弹窗之后:两层 LnModal 同 z-index,后挂载的 Teleport 节点才能盖在编辑弹窗之上 -->
    <FolderPickModal :open="pickOpen" @update:open="pickOpen = $event" @confirm="onPicked" />

    <InboxDetailModal
      v-model:open="detailOpen"
      :row="detailRow"
      :target-label="detailRow ? (detailRow.inboxTarget || filterTargetLabel) : ''"
      :busy="busy"
      @archive="archiveRows([$event])"
      @discard="discardRows([$event])"
      @restore="restoreRow"
      @download="downloadRow"
    />

    <!-- 收集二维码 -->
    <LnModal v-model="qrOpen" title="收集箱二维码" width="380px">
      <div v-if="qrItem" class="ibqr">
        <div class="ibqr__frame">
          <img class="ibqr__img" :src="qrUrl" :alt="`${qrItem.name} 二维码`" loading="lazy" decoding="async">
        </div>
        <b class="ibqr__name">{{ qrItem.name }}</b>
        <span class="ibqr__hint">扫码打开公开上传页 · {{ expiryText(qrItem.expiresAt, nowMs) }}</span>
        <div class="ibqr__link" title="点击复制" @click="copyText(qrLink, '收集链接已复制')">
          <LnIcon name="link" :size="13" />
          <span class="ibqr__url">{{ qrLink }}</span>
          <LnIcon name="copy" :size="13" />
        </div>
      </div>
      <template #footer>
        <LnBtn v-if="qrLink" size="sm" variant="tonal" icon="copy" @click="copyText(qrLink, '收集链接已复制')">复制链接</LnBtn>
        <LnBtn v-if="qrLink" size="sm" variant="tonal" icon="external" @click="openQrPage">打开页面</LnBtn>
        <LnBtn size="sm" variant="ghost" @click="qrOpen = false">关闭</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.ibpage { display: flex; flex-direction: column; gap: var(--sp-4); }
.ibpage__sub { font-size: var(--fs-caption); color: var(--l-text-dim); }
.ibpage__loading { display: grid; place-items: center; min-height: 240px; }
.ibpage__inline-err { display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-radius: var(--radius-md); background: var(--l-danger); background: color-mix(in srgb, var(--l-danger) 10%, transparent); color: var(--l-danger); font-size: var(--fs-sm); }
.ibpage__foot { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); }

.ibstats { display: grid; grid-template-columns: repeat(4, minmax(0, 1fr)); gap: var(--sp-3); }
.ibstat {
  display: flex; align-items: center; gap: var(--sp-3); min-width: 0;
  padding: var(--sp-4); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.ibstat:hover { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 32%, var(--l-outline)); box-shadow: var(--sh-1); }
.ibstat.hot { border-color: var(--l-amber); border-color: color-mix(in srgb, var(--l-amber) 42%, var(--l-outline)); background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 5%, var(--l-surface)); }
.ibstat__ic { display: grid; place-items: center; flex: none; width: 40px; height: 40px; border-radius: var(--radius-md); }
.ibstat__ic--p { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 12%, transparent); color: var(--l-primary); }
.ibstat__ic--g { background: var(--l-success); background: color-mix(in srgb, var(--l-success) 13%, transparent); color: var(--l-success); }
.ibstat__ic--a { background: var(--l-amber); background: color-mix(in srgb, var(--l-amber) 16%, transparent); color: var(--l-amber); }
.ibstat__ic--b { background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 10%, transparent); color: var(--l-primary); }
.ibstat__tx { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.ibstat__label { font-size: var(--fs-caption); color: var(--l-text-dim); }
.ibstat__num { font-size: var(--fs-2xl); line-height: 1.2; font-weight: var(--fw-bold); color: var(--l-text); font-variant-numeric: tabular-nums; }
.ibstat__sub { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.ibgrid {
  display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: var(--sp-4);
  padding: 4px; margin: -4px;
}
.ibadd {
  display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 6px;
  min-height: 240px; padding: var(--sp-4);
  border: var(--l-primary);  border: 1.5px dashed color-mix(in srgb, var(--l-primary) 35%, var(--l-outline));
  border-radius: var(--radius-lg); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 3%, transparent);
  color: var(--l-text-dim); cursor: pointer; text-align: center;
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.ibadd:hover { border-color: var(--l-primary); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 7%, transparent); transform: translateY(-2px); }
.ibadd:focus-visible { outline: 2px solid var(--l-primary); outline-offset: 2px; }
.ibadd__ic { display: grid; place-items: center; width: 44px; height: 44px; border-radius: var(--radius-lg); background: var(--l-primary); background: color-mix(in srgb, var(--l-primary) 12%, transparent); color: var(--l-primary); margin-bottom: 4px; }
.ibadd b { font-size: var(--fs-md); font-weight: var(--fw-semibold); color: var(--l-text); }
.ibadd small { font-size: var(--fs-caption); color: var(--l-text-dim); }

.ibqr { display: flex; flex-direction: column; align-items: center; gap: var(--sp-2); }
.ibqr__frame { display: grid; place-items: center; padding: var(--sp-3); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-lg); background: var(--l-surface); }
.ibqr__img { display: block; width: 220px; height: 220px; border-radius: var(--radius-sm); }
.ibqr__name { font-size: var(--fs-md); font-weight: var(--fw-semibold); color: var(--l-text); text-align: center; overflow-wrap: anywhere; }
.ibqr__hint { font-size: var(--fs-caption); color: var(--l-text-dim); text-align: center; }
.ibqr__link {
  display: flex; align-items: center; gap: 6px; width: 100%; max-width: 100%; min-width: 0;
  height: 34px; padding: 0 10px; border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-pill);
  background: var(--l-surface-high); color: var(--l-text-dim); font-size: var(--fs-caption); cursor: pointer;
}
.ibqr__link:hover { border-color: var(--l-primary); color: var(--l-primary); }
.ibqr__url { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--l-text); font-family: ui-monospace, SFMono-Regular, Menlo, monospace; }

@media (max-width: 900px) { .ibstats { grid-template-columns: repeat(2, minmax(0, 1fr)); } }
@media (max-width: 720px) {
  .ibgrid { grid-template-columns: 1fr; }
  .ibstat__num { font-size: var(--fs-xl); }
}
</style>