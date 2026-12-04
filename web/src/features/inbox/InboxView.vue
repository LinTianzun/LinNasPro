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
import { askConfirm } from '@/lib/confirm'

const app = useAppStore()
const items = ref<InboxItem[]>([])
const loading = ref(false)
const selected = ref<Record<string, string[]>>({})
/** 两栏布局下右侧详情对应的收集箱。 */
const activeId = ref('')
const activeBox = computed(() => items.value.find((it) => it.id === activeId.value) ?? items.value[0])
/** 收集码:把内部 id 前 4 位转成易念的短码(例如 LN-3F2A)。 */
function codeOf(it: InboxItem): string {
  return 'LN-' + it.id.replace(/-/g, '').slice(0, 4).toUpperCase()
}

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
    if (!items.value.some((it) => it.id === activeId.value)) activeId.value = items.value[0]?.id ?? ''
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
  if (!await askConfirm(`丢弃 ${names.length} 个待审核文件?此操作不可恢复。`)) return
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
  if (!await askConfirm(`删除收集箱「${it.name}」?待审核文件会一并删除,链接立即失效。`)) return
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

    <div v-if="loading" class="inbox__loading"><LnSpinner /></div>

    <div v-else-if="items.length === 0" class="pgcard">
      <LnEmptyState
        icon="upload"
        title="还没有上传收集箱"
        hint="创建一个只允许上传、不允许浏览的收集链接;对方上传后由你审核再归档到指定目录"
      />
    </div>

    <div v-else class="inbox__cols">
      <!-- 左:收集箱列表 -->
      <aside class="ibox-list">
        <div class="ibox-list__hd">
          <span>收集箱</span>
          <span class="ibox-list__n">{{ items.length }}</span>
        </div>
        <button
          v-for="it in items"
          :key="it.id"
          class="ibox-item"
          :class="{ on: activeBox?.id === it.id, dead: isExpired(it) }"
          type="button"
          @click="activeId = it.id"
        >
          <span class="ibox-item__ic"><LnIcon name="upload" :size="16" /></span>
          <span class="ibox-item__tx">
            <b>{{ it.name }}</b>
            <small>{{ codeOf(it) }} · 已收 {{ it.received }} 个</small>
          </span>
          <span class="ibox-item__state" :class="isExpired(it) ? 'bad' : 'ok'">
            {{ isExpired(it) ? '已过期' : '进行中' }}
          </span>
        </button>
      </aside>

      <!-- 右:详情 + 提交记录 -->
      <section v-if="activeBox" class="ibox-detail">
        <header class="ibox-detail__hd">
          <span class="ibox-detail__cover"><LnIcon name="upload" :size="20" /></span>
          <div class="ibox-detail__titles">
            <strong>{{ activeBox.name }}</strong>
            <span :title="activeBox.targetVpath">归档到 {{ targetLabel(activeBox) }}</span>
          </div>
          <LnChip :active="!isExpired(activeBox)">{{ isExpired(activeBox) ? '已过期' : '进行中' }}</LnChip>
          <div class="ibox-detail__acts">
            <LnBtn variant="tonal" size="sm" icon="copy" @click="copyLink(activeBox)">复制链接</LnBtn>
            <LnBtn variant="ghost" size="sm" icon="trash" @click="removeInbox(activeBox)">删除</LnBtn>
          </div>
        </header>

        <div class="ibox-detail__grid">
          <div class="ibox-detail__qr">
            <span class="ibox-detail__qrhint">二维码</span>
            <b>{{ codeOf(activeBox) }}</b>
            <small>在手机 App「上传收集箱」里扫码或输入收集码</small>
          </div>
          <dl class="ibox-detail__kv">
            <div><dt>收集码</dt><dd>{{ codeOf(activeBox) }}</dd></div>
            <div><dt>有效期</dt><dd>{{ activeBox.expiresAt > 0 ? fmtTime(activeBox.expiresAt) + ' 到期' : '永久' }}</dd></div>
            <div><dt>已收集</dt><dd>{{ activeBox.received }} 个</dd></div>
            <div><dt>数量上限</dt><dd>最多 {{ activeBox.maxFiles }} 个 · 单文件 ≤ {{ activeBox.maxFileMb }} MB</dd></div>
            <div><dt>类型限制</dt><dd>{{ activeBox.allowedExts.length ? activeBox.allowedExts.join(', ') : '不限' }}</dd></div>
            <div><dt>访问密码</dt><dd>{{ activeBox.hasPassword ? '需要' : '不需要' }}</dd></div>
          </dl>
        </div>

        <div class="ibox-detail__table">
          <div class="ibox-detail__tr ibox-detail__tr--head">
            <span class="ibox-detail__check">
              <button class="ibox__checkbtn" type="button" title="全选" @click="toggleAll(activeBox)">
                <LnIcon :name="picked(activeBox).length === activeBox.pending.length && activeBox.pending.length > 0 ? 'check-square' : 'square'" :size="16" />
              </button>
            </span>
            <span>文件名</span>
            <span>大小</span>
            <span>操作</span>
          </div>
          <div v-for="f in activeBox.pending" :key="f.name" class="ibox-detail__tr">
            <span class="ibox-detail__check">
              <button class="ibox__checkbtn" type="button" @click="toggleFile(activeBox, f.name)">
                <LnIcon :name="picked(activeBox).includes(f.name) ? 'check-square' : 'square'" :size="16" />
              </button>
            </span>
            <span class="ibox__fname" :title="f.name">{{ f.name }}</span>
            <span class="ibox__fsize">{{ fmtSize(f.size) }}</span>
            <span class="ibox-detail__ops">
              <button type="button" class="ibox-detail__op" @click="doArchive(activeBox, [f.name])">归档</button>
              <button type="button" class="ibox-detail__op ibox-detail__op--danger" @click="doDiscard(activeBox, [f.name])">丢弃</button>
            </span>
          </div>
          <LnEmptyState
            v-if="!activeBox.pending.length"
            compact
            icon="inbox"
            title="暂无待审核文件"
            hint="把收集链接发给对方,上传的文件会先出现在这里等你审核。"
          />
        </div>

        <footer class="ibox-detail__ft">
          <span class="inbox__dim">
            已选 {{ picked(activeBox).length }} / {{ activeBox.pending.length }} 个 · 共 {{ fmtSize(activeBox.pendingBytes) }}
          </span>
          <div class="ibox-detail__bulk">
            <LnBtn variant="primary" size="sm" icon="check" @click="doArchive(activeBox, picked(activeBox))">归档选中</LnBtn>
            <LnBtn variant="tonal" size="sm" icon="archive" @click="doArchive(activeBox, activeBox.pending.map((p) => p.name))">全部归档</LnBtn>
            <LnBtn variant="danger" size="sm" icon="trash" @click="doDiscard(activeBox, picked(activeBox))">丢弃选中</LnBtn>
          </div>
        </footer>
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
</template>

<style scoped>
.inbox__loading { display: grid; place-items: center; min-height: 240px; }
.inbox__cols {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: var(--sp-4);
  align-items: start;
}
.ibox-list {
  display: flex; flex-direction: column; gap: 4px;
  padding: var(--sp-2);
  border: 1px solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); box-shadow: var(--card-shadow);
}
.ibox-list__hd {
  display: flex; align-items: center; justify-content: space-between;
  padding: 4px 6px 8px;
  font-size: var(--fs-caption); font-weight: 600; color: var(--l-text-dim);
}
.ibox-list__n {
  padding: 0 7px; border-radius: var(--radius-pill);
  background: var(--l-surface-high); color: var(--l-text); font-size: 11px;
}
.ibox-item {
  display: flex; align-items: center; gap: 10px;
  padding: 9px 10px; border-radius: var(--radius-md);
  text-align: left; cursor: pointer;
  transition: background var(--dur-fast) var(--ease);
}
.ibox-item:hover { background: var(--l-surface-high); }
.ibox-item.on { background: var(--l-surface); background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface)); }
.ibox-item.dead { opacity: 0.66; }
.ibox-item__ic {
  display: grid; place-items: center; flex: none;
  width: 30px; height: 30px; border-radius: 9px;
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary);
}
.ibox-item__tx { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.ibox-item__tx b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ibox-item__tx small { font-size: 11px; color: var(--l-text-dim); }
.ibox-item__state { flex: none; font-size: 10.5px; font-weight: 600; padding: 2px 7px; border-radius: var(--radius-pill); }
.ibox-item__state.ok { background: rgb(22 163 74 / 0.16); background: color-mix(in srgb, var(--l-success) 16%, transparent); color: var(--l-success); }
.ibox-item__state.bad { background: rgb(220 38 38 / 0.13); background: color-mix(in srgb, var(--l-danger) 13%, transparent); color: var(--l-danger); }
.ibox-detail {
  display: flex; flex-direction: column; gap: var(--sp-3);
  padding: var(--sp-4);
  border: 1px solid var(--l-outline); border-radius: var(--radius-lg);
  background: var(--l-surface); box-shadow: var(--card-shadow);
}
.ibox-detail__hd { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.ibox-detail__cover {
  display: grid; place-items: center; flex: none;
  width: 40px; height: 40px; border-radius: var(--radius-md);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, transparent); color: var(--l-primary);
}
.ibox-detail__titles { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.ibox-detail__titles strong { font-size: var(--fs-md); color: var(--l-text); }
.ibox-detail__titles span { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ibox-detail__acts { display: flex; gap: var(--sp-2); }
.ibox-detail__grid { display: grid; grid-template-columns: 180px minmax(0, 1fr); gap: var(--sp-3); }
.ibox-detail__qr {
  display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 4px;
  min-height: 148px; padding: var(--sp-3);
  border: 1px solid var(--l-text-dim); /* fallback: color-mix 不支持时 */
  border: 1px dashed color-mix(in srgb, var(--l-text-dim) 34%, transparent);
  border-radius: var(--radius-md);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface-high) 60%, var(--l-surface));
  text-align: center;
}
.ibox-detail__qrhint { font-size: 11px; color: var(--l-text-dim); letter-spacing: 0.12em; }
.ibox-detail__qr b { font-size: var(--fs-lg); font-weight: 700; letter-spacing: 0.06em; }
.ibox-detail__qr small { font-size: 10.5px; color: var(--l-text-dim); line-height: 1.5; }
.ibox-detail__kv { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px var(--sp-3); margin: 0; align-content: start; }
.ibox-detail__kv > div { display: flex; flex-direction: column; gap: 2px; }
.ibox-detail__kv dt { font-size: 11px; color: var(--l-text-dim); }
.ibox-detail__kv dd { margin: 0; font-size: var(--fs-caption); color: var(--l-text); }
.ibox-detail__table {
  display: flex; flex-direction: column;
  border: 1px solid var(--l-outline); border-radius: var(--radius-md);
  overflow: hidden;
}
.ibox-detail__tr {
  display: grid; grid-template-columns: 40px minmax(0, 1fr) 90px 120px;
  align-items: center; gap: var(--sp-2);
  padding: 7px 12px;
  font-size: var(--fs-sm);
  border-bottom: var(--stroke) solid var(--l-outline);
}
.ibox-detail__tr:last-child { border-bottom: none; }
.ibox-detail__tr:hover { background: var(--l-surface-high); }
.ibox-detail__tr--head { font-size: var(--fs-caption); color: var(--l-text-dim); background: var(--l-surface-high); }
.ibox-detail__check { display: flex; align-items: center; }
.ibox-detail__ops { display: flex; gap: 4px; justify-content: flex-end; }
.ibox-detail__op {
  padding: 2px 8px; border-radius: var(--radius-sm);
  font-size: var(--fs-xs); color: var(--l-primary);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 10%, transparent);
}
.ibox-detail__op:hover { background: rgb(40 91 200 / 0.18); background: color-mix(in srgb, var(--l-primary) 18%, transparent); }
.ibox-detail__op--danger { color: var(--l-danger); background: rgb(220 38 38 / 0.10); background: color-mix(in srgb, var(--l-danger) 10%, transparent); }
.ibox-detail__op--danger:hover { background: rgb(220 38 38 / 0.18); background: color-mix(in srgb, var(--l-danger) 18%, transparent); }
.ibox-detail__empty { margin: 0; padding: var(--sp-4); text-align: center; font-size: var(--fs-sm); color: var(--l-text-dim); }
.ibox-detail__ft { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; padding-top: var(--sp-2); border-top: var(--stroke) solid var(--l-outline); }
.ibox-detail__bulk { display: flex; gap: var(--sp-2); flex-wrap: wrap; }
@media (max-width: 1080px) {
  .inbox__cols { grid-template-columns: 1fr; }
  .ibox-detail__grid { grid-template-columns: 1fr; }
  .ibox-detail__kv { grid-template-columns: 1fr; }
}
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
