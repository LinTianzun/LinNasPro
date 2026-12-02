<script setup lang="ts">
// 上传收集箱:创建只上传、不浏览的收集入口,审核待上传文件后归档到目标目录。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnChip from '@/components/ui/LnChip.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSelect from '@/components/ui/LnSelect.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import {
  archiveInbox,
  createInbox,
  deleteInbox,
  discardInbox,
  listInboxes,
  type InboxItem,
} from '@/api/modules/inbox'
import { toast } from '@/stores/toast'
import { useAppStore } from '@/stores/app'
import LnPageHead from '@/components/ui/LnPageHead.vue'
import { fmtSize, fmtTime } from '@/lib/format'

const app = useAppStore()
const items = ref<InboxItem[]>([])
const loading = ref(false)
const selected = ref<Record<string, string[]>>({})

async function load() {
  loading.value = true
  try {
    const r = await listInboxes()
    items.value = r.items ?? []
    const next: Record<string, string[]> = {}
    for (const it of items.value) {
      const kept = (selected.value[it.id] ?? []).filter((n) => it.pending.some((p) => p.name === n))
      if (kept.length) next[it.id] = kept
    }
    selected.value = next
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取收集箱失败', 'err')
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

const nowSec = () => Date.now() / 1000
const isExpired = (it: InboxItem) => it.expiresAt > 0 && nowSec() > it.expiresAt

function fullUrl(it: InboxItem): string {
  return `${location.origin}/c/${it.id}`
}
async function copyLink(it: InboxItem) {
  try {
    await navigator.clipboard.writeText(fullUrl(it))
    toast('收集链接已复制', 'ok')
  } catch {
    toast(`复制失败,请手动复制:${fullUrl(it)}`, 'err')
  }
}

function picked(it: InboxItem): string[] {
  return selected.value[it.id] ?? []
}
function toggleFile(it: InboxItem, name: string) {
  const cur = picked(it)
  selected.value = {
    ...selected.value,
    [it.id]: cur.includes(name) ? cur.filter((n) => n !== name) : [...cur, name],
  }
}
function toggleAll(it: InboxItem) {
  const all = it.pending.map((p) => p.name)
  selected.value = { ...selected.value, [it.id]: picked(it).length === all.length ? [] : all }
}
function clearSel(it: InboxItem) {
  selected.value = { ...selected.value, [it.id]: [] }
}

async function doArchive(it: InboxItem, names: string[]) {
  if (!names.length) {
    toast('请先选择文件', 'err')
    return
  }
  try {
    const r = await archiveInbox(it.id, names)
    if (r.errors?.length) toast(`已归档 ${r.moved} 个,${r.errors.length} 个失败`, 'err')
    else toast(`已归档 ${r.moved} 个文件`, 'ok')
    clearSel(it)
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '归档失败', 'err')
  }
}

async function doDiscard(it: InboxItem, names: string[]) {
  if (!names.length) {
    toast('请先选择文件', 'err')
    return
  }
  if (!confirm(`丢弃 ${names.length} 个待审核文件?此操作不可恢复。`)) return
  try {
    await discardInbox(it.id, names)
    toast('已丢弃', 'ok')
    clearSel(it)
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '丢弃失败', 'err')
  }
}

async function removeInbox(it: InboxItem) {
  if (!confirm(`删除收集箱「${it.name}」?待审核文件会一并删除,链接立即失效。`)) return
  try {
    await deleteInbox(it.id)
    toast('收集箱已删除', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

// ---------- 创建 ----------
const createOpen = ref(false)
const pickOpen = ref(false)
const targetVpath = ref('')
const name = ref('')
const expiresHours = ref(72)
const maxFiles = ref(50)
const maxFileMb = ref(512)
const exts = ref('')
const password = ref('')
const busy = ref(false)
const createdUrl = ref('')

const EXPIRES = [
  { value: 24, label: '24 小时' },
  { value: 72, label: '3 天' },
  { value: 168, label: '7 天' },
  { value: 720, label: '30 天' },
]

function beginCreate() {
  targetVpath.value = ''
  name.value = ''
  expiresHours.value = 72
  maxFiles.value = 50
  maxFileMb.value = 512
  exts.value = ''
  password.value = ''
  createdUrl.value = ''
  pickOpen.value = true
}
function onPicked(dest: string) {
  pickOpen.value = false
  targetVpath.value = dest
  createOpen.value = true
}
async function doCreate() {
  if (!targetVpath.value || busy.value) return
  busy.value = true
  try {
    const r = await createInbox({
      name: name.value.trim() || undefined,
      targetVpath: targetVpath.value,
      expiresHours: Number(expiresHours.value) || undefined,
      maxFiles: Number(maxFiles.value) || undefined,
      maxFileMb: Number(maxFileMb.value) || undefined,
      allowedExts: exts.value.split(/[,;，\s]+/).filter(Boolean),
      password: password.value || undefined,
    })
    createdUrl.value = `${location.origin}${r.url}`
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  } finally {
    busy.value = false
  }
}
async function copyCreated() {
  try {
    await navigator.clipboard.writeText(createdUrl.value)
    toast('收集链接已复制', 'ok')
  } catch {
    toast('复制失败,请手动选择复制', 'err')
  }
}

const totalPending = computed(() => items.value.reduce((a, it) => a + it.pending.length, 0))

// 归档目标显示:把 /libX/... 里的库 id 换成库名(接口只回 lib id),否则界面上会出现 "lib3" 这种内部标识
function targetLabel(it: { targetVpath?: string; targetName?: string }): string {
  const vp = it.targetVpath || ''
  const m = /^\/(lib\d+)(\/.*)?$/.exec(vp)
  if (!m) return it.targetName || vp || '—'
  const lib = app.enabledLibs.find((l) => l.id === m[1])
  const name = lib?.name ?? m[1]
  const rest = (m[2] || '').replace(/^\/+/, '')
  return rest ? `${name} / ${rest}` : name
}
</script>

<template>
  <div class="pg">
    <LnPageHead
      :crumb="[{ label: '安全' }, { label: '上传收集箱' }]"
      title="上传收集箱"
      sub="只能上传、不能浏览的收集链接;对方上传后由你审核,再归档到指定目录"
    >
      <template #meta>
        <div class="inbox__stat">
          <span>共 <b>{{ items.length }}</b> 个收集箱</span>
          <span v-if="totalPending > 0" class="inbox__statpend">待审核 {{ totalPending }}</span>
        </div>
      </template>
      <template #actions>
        <LnBtn variant="primary" size="sm" icon="plus" @click="beginCreate">新建收集箱</LnBtn>
      </template>
    </LnPageHead>

    <div class="pgcard">
    <div v-if="loading" class="pgcenter"><LnSpinner /></div>
    <LnEmptyState
      v-else-if="items.length === 0"
      icon="upload"
      title="还没有上传收集箱"
      hint="创建一个只允许上传、不允许浏览的收集链接;对方上传后由你审核再归档到指定目录"
    />

    <div v-else class="inbox__list">
      <section v-for="it in items" :key="it.id" class="ibox" :class="{ 'ibox--dead': isExpired(it) }">
        <div class="ibox__head">
          <span class="ibox__cover"><LnIcon name="upload" :size="20" /></span>
          <div class="ibox__titles">
            <strong>{{ it.name }}</strong>
            <span :title="it.targetVpath">归档到 {{ targetLabel(it) }}</span>
          </div>
          <LnChip :active="!isExpired(it)">{{ isExpired(it) ? '已过期' : '进行中' }}</LnChip>
          <LnBtn variant="tonal" size="sm" icon="copy" @click="copyLink(it)">复制链接</LnBtn>
        </div>

        <p class="ibox__meta">
          最多 {{ it.maxFiles }} 个 · 单文件 ≤ {{ it.maxFileMb }} MB ·
          {{ it.allowedExts.length ? `类型 ${it.allowedExts.join(', ')}` : '类型不限' }}
          <template v-if="it.hasPassword"> · 需密码</template>
          · 已收 {{ it.received }} 个
          <template v-if="it.expiresAt > 0"> · {{ fmtTime(it.expiresAt) }} 到期</template>
          <template v-else> · 永久</template>
        </p>

        <div v-if="it.pending.length" class="ibox__pending">
          <div class="ibox__pending-head">
            <button class="ibox__checkbtn" type="button" @click="toggleAll(it)">
              <LnIcon :name="picked(it).length === it.pending.length ? 'check-square' : 'square'" :size="16" />
              全选
            </button>
            <span class="inbox__dim">{{ it.pending.length }} 个 · {{ fmtSize(it.pendingBytes) }}</span>
          </div>
          <ul class="ibox__files">
            <li v-for="f in it.pending" :key="f.name" class="ibox__file">
              <button class="ibox__checkbtn" type="button" @click="toggleFile(it, f.name)">
                <LnIcon :name="picked(it).includes(f.name) ? 'check-square' : 'square'" :size="16" />
              </button>
              <span class="ibox__fname" :title="f.name">{{ f.name }}</span>
              <span class="ibox__fsize">{{ fmtSize(f.size) }}</span>
            </li>
          </ul>
          <div class="ibox__ops">
            <LnBtn variant="primary" size="sm" icon="check" @click="doArchive(it, picked(it))">归档选中</LnBtn>
            <LnBtn variant="tonal" size="sm" icon="archive" @click="doArchive(it, it.pending.map((p) => p.name))">全部归档</LnBtn>
            <LnBtn variant="danger" size="sm" icon="trash" @click="doDiscard(it, picked(it))">丢弃选中</LnBtn>
          </div>
        </div>
        <p v-else class="ibox__empty">暂无待审核文件,把收集链接发给对方即可开始接收</p>

        <div class="ibox__foot">
          <LnBtn variant="ghost" size="sm" icon="trash" @click="removeInbox(it)">删除收集箱</LnBtn>
        </div>
      </section>
    </div>

    <FolderPickModal :open="pickOpen" @update:open="pickOpen = $event" @confirm="onPicked" />

    <LnModal v-model="createOpen" title="新建上传收集箱" width="460px">
      <p v-if="createdUrl" class="ibox__created">
        已创建,把下面的链接发给对方即可上传:<br>
        <code class="ibox__url">{{ createdUrl }}</code>
      </p>
      <div v-else class="ibox__form">
        <LnField label="归档目标目录(已选择)">
          <span class="ibox__target">{{ targetVpath }}</span>
        </LnField>
        <LnField label="收集箱名称" hint="留空则使用默认名称">
          <LnInput v-model="name" placeholder="例如:朋友照片收集" />
        </LnField>
        <LnField label="有效期">
          <LnSelect v-model="expiresHours" :options="EXPIRES" full />
        </LnField>
        <LnField label="最多文件数" hint="达到上限后不再接收">
          <LnInput v-model.number="maxFiles" placeholder="50" />
        </LnField>
        <LnField label="单文件大小上限 (MB)">
          <LnInput v-model.number="maxFileMb" placeholder="512" />
        </LnField>
        <LnField label="允许的扩展名" hint="逗号分隔,留空表示不限,如 jpg,png,mp4">
          <LnInput v-model="exts" placeholder="留空 = 不限" />
        </LnField>
        <LnField label="访问密码" hint="留空则拿到链接即可上传">
          <LnInput v-model="password" type="password" placeholder="可选" />
        </LnField>
      </div>
      <template #footer>
        <template v-if="createdUrl">
          <LnBtn variant="tonal" icon="copy" @click="copyCreated">复制链接</LnBtn>
          <LnBtn variant="primary" @click="createOpen = false">完成</LnBtn>
        </template>
        <template v-else>
          <LnBtn variant="ghost" @click="createOpen = false">取消</LnBtn>
          <LnBtn variant="primary" :loading="busy" :disabled="!targetVpath" @click="doCreate">创建</LnBtn>
        </template>
      </template>
    </LnModal>
    </div>
  </div>
</template>

<style scoped>
.inbox__stat { display: flex; align-items: center; gap: var(--sp-3); margin-top: 8px; font-size: var(--fs-caption); color: var(--l-text-dim); }
.inbox__stat b { color: var(--l-text); font-size: var(--fs-sm); }
.inbox__statpend { color: var(--l-amber); font-weight: 600; }
.inbox__list { display: flex; flex-direction: column; gap: var(--sp-3); }

.ibox {
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  padding: var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.ibox--dead { opacity: 0.65; }
.ibox__head { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.ibox__cover {
  width: 38px; height: 38px; border-radius: var(--radius-md);
  display: inline-flex; align-items: center; justify-content: center;
  background: var(--l-surface-high); color: var(--l-primary); flex: none;
}
.ibox__titles { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.ibox__titles strong { font-size: var(--fs-md); }
.ibox__titles span {
  font-size: var(--fs-xs); color: var(--l-text-dim);
  overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
}
.ibox__meta { font-size: var(--fs-caption); color: var(--l-text-dim); }
.ibox__empty { font-size: var(--fs-sm); color: var(--l-text-dim); }
.ibox__pending {
  border-top: var(--stroke) solid var(--l-outline);
  padding-top: var(--sp-2);
  display: flex; flex-direction: column; gap: var(--sp-2);
}
.ibox__pending-head { display: flex; align-items: center; gap: var(--sp-3); }
.ibox__checkbtn { display: inline-flex; align-items: center; gap: 6px; color: var(--l-text-dim); font-size: var(--fs-sm); }
.ibox__files { display: flex; flex-direction: column; gap: 2px; max-height: 240px; overflow-y: auto; }
.ibox__file { display: flex; align-items: center; gap: var(--sp-2); padding: 4px 6px; border-radius: var(--radius-sm); }
.ibox__file:hover { background: var(--l-surface-high); }
.ibox__fname { flex: 1; min-width: 0; font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ibox__fsize { font-size: var(--fs-xs); color: var(--l-text-dim); }
.ibox__ops { display: flex; gap: var(--sp-2); flex-wrap: wrap; }
.ibox__foot { border-top: var(--stroke) solid var(--l-outline); padding-top: var(--sp-2); display: flex; justify-content: flex-end; }

.ibox__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.ibox__target { font-size: var(--fs-sm); color: var(--l-text); word-break: break-all; }
.ibox__created { font-size: var(--fs-sm); color: var(--l-text-dim); }
.ibox__url {
  display: block; margin-top: var(--sp-2); padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high); border-radius: var(--radius-sm);
  font-size: var(--fs-sm); color: var(--l-primary); word-break: break-all; user-select: all;
}
</style>
