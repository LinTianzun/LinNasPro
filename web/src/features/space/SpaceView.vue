<script setup lang="ts">
// 对话空间:单账号收件箱。Web 与 Android 共享同一份消息,
// 打开时拉最近 50 条,之后按 seq 游标轮询补齐;附件走独立分块上传。
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import {
  deleteSpaceMessage,
  listSpaceMessages,
  saveSpaceAttachment,
  sendSpaceMessage,
  uploadSpaceAttachment,
  type SpaceAttachment,
  type SpaceMessage,
} from '@/api/modules/space'
import { streamUrl } from '@/api/client'
import { fmtSize, fmtTime, fileIcon } from '@/lib/format'
import { isImageAttachment, isMine, maxSeq, mergeMessages, newClientId, sourceLabel } from '@/lib/space'
import { localDeviceId } from '@/lib/device'
import { toast } from '@/stores/toast'
import { useAppStore } from '@/stores/app'

const PAGE = 50
const app = useAppStore()
/** 本机浏览器设备 ID:用于把「自己发的」放右侧,对端发的放左侧。 */
const myDeviceId = localDeviceId()

const msgs = ref<SpaceMessage[]>([])
const cursor = ref(0)
const hasOlder = ref(false)
const loading = ref(true)
const loadingOlder = ref(false)
const sending = ref(false)
const draft = ref('')
const syncState = ref<'idle' | 'syncing' | 'offline'>('idle')
const listEl = ref<HTMLElement | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const uploading = ref<{ name: string; pct: number } | null>(null)

const deleteTarget = ref<SpaceMessage | null>(null)
const deleting = ref(false)
const saveTarget = ref<SpaceAttachment | null>(null)
const saveOpen = ref(false)
const saving = ref(false)

let timer: number | undefined
let nearBottom = true
let reportedSeq = 0

async function reportRead(seq: number) {
  if (seq <= 0 || seq <= reportedSeq) return
  try {
    await app.readSpace(seq)
    reportedSeq = Math.max(reportedSeq, seq)
  } catch {
    /* 已读上报失败不影响消息收发,下一次同步会重试 */
  }
}

const syncText = computed(() => {
  if (syncState.value === 'offline') return '连接中断，正在重试'
  if (syncState.value === 'syncing') return '同步中…'
  return '已同步'
})

function onScroll() {
  const el = listEl.value
  if (!el) return
  nearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 120
}

function scrollToBottom(force = false) {
  void nextTick(() => {
    const el = listEl.value
    if (!el) return
    if (force || nearBottom) el.scrollTop = el.scrollHeight
  })
}

/** 首次加载与手动刷新:取最近一页,直接覆盖本地列表。 */
async function loadLatest() {
  syncState.value = 'syncing'
  try {
    const r = await listSpaceMessages({ limit: PAGE })
    msgs.value = r.messages
    cursor.value = Math.max(r.latest, maxSeq(r.messages))
    hasOlder.value = r.messages.length >= PAGE && (r.messages[0]?.seq ?? 0) > 1
    syncState.value = 'idle'
    scrollToBottom(true)
    void reportRead(cursor.value)
  } catch (e) {
    syncState.value = 'offline'
    toast(e instanceof Error ? e.message : '读取消息失败', 'err')
  } finally {
    loading.value = false
  }
}

/** 增量补齐:按 after 游标拉新消息,断线重连后也能补回。 */
async function pull() {
  if (loading.value || syncState.value === 'syncing') return
  syncState.value = 'syncing'
  try {
    const r = await listSpaceMessages({ after: cursor.value, limit: PAGE })
    if (r.messages.length > 0) {
      msgs.value = mergeMessages(msgs.value, r.messages)
      cursor.value = Math.max(cursor.value, r.latest, maxSeq(r.messages))
      scrollToBottom()
    } else if (r.latest > cursor.value) {
      cursor.value = r.latest
    }
    syncState.value = 'idle'
    void reportRead(cursor.value)
  } catch {
    syncState.value = 'offline'
  }
}

async function loadOlder() {
  const first = msgs.value[0]
  if (!first || loadingOlder.value) return
  loadingOlder.value = true
  const el = listEl.value
  const prevHeight = el?.scrollHeight ?? 0
  const prevTop = el?.scrollTop ?? 0
  try {
    const r = await listSpaceMessages({ before: first.seq, limit: PAGE })
    msgs.value = mergeMessages(msgs.value, r.messages)
    hasOlder.value = r.messages.length >= PAGE && (msgs.value[0]?.seq ?? 0) > 1
    await nextTick()
    if (el) el.scrollTop = prevTop + (el.scrollHeight - prevHeight)
  } catch (e) {
    toast(e instanceof Error ? e.message : '加载更早消息失败', 'err')
  } finally {
    loadingOlder.value = false
  }
}

async function sendText() {
  const text = draft.value.trim()
  if (!text || sending.value) return
  sending.value = true
  try {
    const m = await sendSpaceMessage({ text, clientId: newClientId() })
    msgs.value = mergeMessages(msgs.value, [m])
    cursor.value = Math.max(cursor.value, m.seq)
    draft.value = ''
    nearBottom = true
    scrollToBottom(true)
    void reportRead(cursor.value)
  } catch (e) {
    toast(e instanceof Error ? e.message : '发送失败', 'err')
  } finally {
    sending.value = false
  }
}

function pickFiles() {
  fileInput.value?.click()
}

async function onFilesPicked(e: Event) {
  const input = e.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  for (const f of files) {
    await uploadAndSend(f)
  }
}

/** 上传一个文件,完成后自动作为一条消息发出(可带上输入框里的文字)。 */
async function uploadAndSend(file: File) {
  if (uploading.value) {
    toast('请等待当前文件上传完成', 'info')
    return
  }
  uploading.value = { name: file.name, pct: 0 }
  try {
    const att = await uploadSpaceAttachment(file, (p) => {
      if (uploading.value) uploading.value.pct = p
    })
    const text = draft.value.trim()
    const m = await sendSpaceMessage({
      text,
      clientId: newClientId(),
      attachments: [att.id],
    })
    draft.value = ''
    msgs.value = mergeMessages(msgs.value, [m])
    cursor.value = Math.max(cursor.value, m.seq)
    nearBottom = true
    scrollToBottom(true)
    void reportRead(cursor.value)
  } catch (e) {
    toast(e instanceof Error ? e.message : '上传失败', 'err')
  } finally {
    uploading.value = null
  }
}

function openImage(a: SpaceAttachment) {
  window.open(streamUrl('/api/space/attachment', { id: a.id }), '_blank', 'noopener')
}

function beginSave(a: SpaceAttachment) {
  saveTarget.value = a
  saveOpen.value = true
}

async function onSaveDir(vpath: string) {
  const att = saveTarget.value
  if (!att || saving.value) return
  saving.value = true
  try {
    const r = await saveSpaceAttachment(att.id, vpath)
    toast(`已保存为 ${r.name}`, 'ok')
    saveOpen.value = false
    saveTarget.value = null
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    saving.value = false
  }
}

async function confirmDelete() {
  const m = deleteTarget.value
  if (!m || deleting.value) return
  deleting.value = true
  try {
    await deleteSpaceMessage(m.seq)
    msgs.value = msgs.value.filter((x) => x.seq !== m.seq)
    deleteTarget.value = null
    toast('消息已删除', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  } finally {
    deleting.value = false
  }
}

function onVisibility() {
  if (!document.hidden) {
    void pull()
    void reportRead(cursor.value)
  }
}

onMounted(() => {
  void loadLatest()
  timer = window.setInterval(() => {
    if (!document.hidden) void pull()
  }, 3000)
  document.addEventListener('visibilitychange', onVisibility)
})

onBeforeUnmount(() => {
  if (timer !== undefined) window.clearInterval(timer)
  document.removeEventListener('visibilitychange', onVisibility)
})
</script>

<template>
  <section class="space">
    <header class="space__head">
      <div class="space__intro">
        <h1 class="space__title">对话空间</h1>
        <p class="space__sub">同一账号的手机与电脑互发文字和文件，附件保存在服务端，不混入普通目录。</p>
      </div>
      <div class="space__side">
        <span class="space__state" :class="`space__state--${syncState}`">
          <i class="space__dot" />{{ syncText }}
        </span>
        <LnBtn variant="ghost" size="sm" icon="refresh" title="立即同步" @click="loadLatest" />
      </div>
    </header>

    <div class="space__panel">
      <div ref="listEl" class="space__list" @scroll="onScroll">
        <div v-if="hasOlder" class="space__older">
          <LnBtn variant="ghost" size="sm" :loading="loadingOlder" @click="loadOlder">加载更早的消息</LnBtn>
        </div>

        <div v-if="loading" class="space__center"><LnSpinner /></div>
        <LnEmptyState
          v-else-if="msgs.length === 0"
          icon="chat"
          title="还没有消息"
          hint="在下方输入文字，或用左侧按钮选择文件；同一账号的手机打开对话空间即可看到。"
        />

        <template v-else>
          <article
            v-for="m in msgs"
            :key="m.seq"
            class="msg"
            :class="isMine(m, myDeviceId) ? 'msg--mine' : 'msg--other'"
          >
          <div class="msg__bubble">
            <p v-if="m.text" class="msg__text">{{ m.text }}</p>

            <div v-if="m.attachments?.length" class="msg__atts">
              <template v-for="a in m.attachments" :key="a.id">
                <button v-if="isImageAttachment(a)" class="att-img" type="button" @click="openImage(a)">
                  <img :src="streamUrl('/api/space/attachment', { id: a.id })" :alt="a.name" loading="lazy" />
                </button>
                <div v-else class="att-file">
                  <LnIcon :name="fileIcon(a.name, false)" :size="22" />
                  <span class="att-file__meta">
                    <span class="att-file__name" :title="a.name">{{ a.name }}</span>
                    <span class="att-file__size">{{ fmtSize(a.size) }}</span>
                  </span>
                </div>
                <div class="att-actions">
                  <a class="att-act" :href="streamUrl('/api/space/attachment', { id: a.id, dl: '1' })" :download="a.name" title="下载">
                    <LnIcon name="download" :size="15" />
                  </a>
                  <button class="att-act" type="button" title="保存到存储库" @click="beginSave(a)">
                    <LnIcon name="folder-plus" :size="15" />
                  </button>
                </div>
              </template>
            </div>
          </div>
          <div class="msg__meta">
            <span class="msg__src" :title="sourceLabel(m)">{{ sourceLabel(m) }}</span>
            <span class="msg__time">{{ fmtTime(m.created) }}</span>
            <button class="msg__del" type="button" title="删除消息" @click="deleteTarget = m">
              <LnIcon name="trash" :size="14" />
            </button>
          </div>
          </article>
        </template>
      </div>

      <footer class="composer">
        <div v-if="uploading" class="composer__prog">
          <span class="composer__prog-text">正在上传 {{ uploading.name }} · {{ Math.round(uploading.pct * 100) }}%</span>
          <span class="composer__bar"><i :style="{ width: `${Math.round(uploading.pct * 100)}%` }" /></span>
        </div>
        <div class="composer__row">
          <button class="composer__attach" type="button" title="发送文件" :disabled="!!uploading" @click="pickFiles">
            <LnIcon name="plus" :size="20" />
          </button>
          <textarea
            v-model="draft"
            class="composer__input"
            rows="2"
            placeholder="输入消息，Enter 发送，Shift + Enter 换行"
            @keydown.enter.exact.prevent="sendText"
          />
          <LnBtn variant="primary" icon="arrow-up" :loading="sending" :disabled="!draft.trim() || sending" @click="sendText">
            发送
          </LnBtn>
        </div>
        <input ref="fileInput" type="file" multiple hidden @change="onFilesPicked" />
      </footer>
    </div>

    <LnModal :model-value="!!deleteTarget" title="删除消息" width="400px" @update:model-value="deleteTarget = null">
      <p class="space__confirm">删除后这条消息及其附件会一并移除，其他设备也会同步消失。</p>
      <template #footer>
        <LnBtn variant="ghost" @click="deleteTarget = null">取消</LnBtn>
        <LnBtn variant="danger" :loading="deleting" @click="confirmDelete">删除</LnBtn>
      </template>
    </LnModal>

    <FolderPickModal :open="saveOpen" @update:open="saveOpen = $event" @confirm="onSaveDir" />
  </section>
</template>

<style scoped>
.space {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  height: calc(100vh - var(--header-h) - var(--sp-8) - var(--sp-4));
  min-height: 420px;
}
.space__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-4);
}
.space__title { font-size: var(--fs-xl); }
.space__sub {
  margin-top: var(--sp-1);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.space__side {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex: none;
}
.space__state {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.space__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--l-success);
}
.space__state--syncing .space__dot { background: var(--l-primary); }
.space__state--offline { color: var(--l-danger); }
.space__state--offline .space__dot { background: var(--l-danger); }

.space__panel {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  overflow: hidden;
}
.space__list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: var(--sp-4) var(--sp-5);
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  background: color-mix(in srgb, var(--l-ink) 35%, var(--l-surface));
}
.space__older { display: flex; justify-content: center; }
.space__center {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: var(--sp-8);
}

.msg {
  display: flex;
  flex-direction: column;
  gap: 4px;
  max-width: 76%;
}
.msg--mine { align-self: flex-end; align-items: flex-end; }
.msg--other { align-self: flex-start; align-items: flex-start; }

.msg__bubble {
  padding: 10px 14px;
  border-radius: 16px;
  max-width: 100%;
  overflow-wrap: anywhere;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.08);
}
.msg--mine .msg__bubble {
  border-bottom-right-radius: 6px;
  background: var(--l-primary);
  color: var(--l-on-primary);
}
.msg--other .msg__bubble {
  border-bottom-left-radius: 6px;
  background: var(--l-surface-high);
  color: var(--l-text);
  border: var(--stroke) solid var(--l-outline);
}
.msg__text { white-space: pre-wrap; font-size: var(--fs-md); line-height: 1.55; }
.msg__atts { display: flex; flex-direction: column; gap: var(--sp-2); margin-top: var(--sp-2); }
.msg__atts:first-child { margin-top: 0; }
.msg__meta {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 0 4px;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.msg__src {
  display: inline-flex;
  align-items: center;
  max-width: 240px;
  padding: 1px 7px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.msg__time { flex: none; }
.msg__del {
  color: var(--l-text-dim);
  padding: 2px;
  border-radius: var(--radius-sm);
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.msg:hover .msg__del { opacity: 1; }
.msg__del:hover { color: var(--l-danger); background: var(--l-surface-high); }

.att-img {
  display: block;
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--l-ink);
  max-width: 320px;
}
.att-img img {
  display: block;
  width: 100%;
  max-height: 320px;
  object-fit: cover;
}
.att-file {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-width: 220px;
  max-width: 340px;
  padding: var(--sp-2);
  border-radius: var(--radius-md);
  background: color-mix(in srgb, var(--l-ink) 10%, var(--l-surface));
  border: var(--stroke) solid var(--l-outline);
}
.msg--mine .att-file {
  background: color-mix(in srgb, var(--l-ink) 26%, var(--l-primary));
  border-color: transparent;
}
.att-file__meta { display: flex; flex-direction: column; min-width: 0; gap: 1px; }
.att-file__name {
  font-size: var(--fs-sm);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.att-file__size { font-size: var(--fs-xs); opacity: 0.8; }
.att-actions { display: flex; gap: 6px; justify-content: flex-end; }
.att-act {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--radius-sm);
  color: inherit;
  background: color-mix(in srgb, var(--l-ink) 18%, transparent);
}
.att-act:hover { background: color-mix(in srgb, var(--l-ink) 32%, transparent); }

.composer {
  border-top: var(--stroke) solid var(--l-outline);
  padding: var(--sp-3);
  background: var(--l-surface);
}
.composer__row { display: flex; align-items: flex-end; gap: var(--sp-2); }
.composer__attach {
  width: 40px;
  height: 40px;
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-md);
  color: var(--l-text-dim);
  background: var(--l-surface-high);
  border: var(--stroke) solid var(--l-outline);
}
.composer__attach:hover:not(:disabled) { color: var(--l-text); border-color: var(--l-primary); }
.composer__attach:disabled { opacity: 0.5; }
.composer__input {
  flex: 1;
  min-height: 40px;
  max-height: 132px;
  resize: vertical;
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-ink);
  color: var(--l-text);
  font-size: var(--fs-md);
  line-height: 1.5;
}
.composer__input:focus { border-color: var(--l-primary); outline: none; }
.composer__prog { margin-bottom: var(--sp-2); }
.composer__prog-text {
  display: block;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  margin-bottom: 4px;
}
.composer__bar {
  display: block;
  height: 4px;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  overflow: hidden;
}
.composer__bar i {
  display: block;
  height: 100%;
  background: var(--l-primary);
  transition: width var(--dur-fast) linear;
}
.space__confirm {
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  line-height: 1.6;
}

@media (max-width: 899px) {
  .space { height: calc(100vh - var(--header-h) - var(--sp-3) * 2); }
  .msg { max-width: 88%; }
  .space__sub { display: none; }
}
@media (hover: none) {
  .msg__del { opacity: 1; }
}
</style>
