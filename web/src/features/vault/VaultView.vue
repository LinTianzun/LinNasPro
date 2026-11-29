<script setup lang="ts">
// 隐私保险箱:未初始化 → 设置密码;已锁 → 解锁;已解锁 → 浏览 / 上传 / 新建 / 预览 / 移动 / 复制 / 重命名 / 删除 / 导入导出 / 改密 / 上锁。
// 媒体预览复用站内播放器与看图组件(不再新开标签页)。
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import Breadcrumb from '@/features/browse/Breadcrumb.vue'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import { useVaultStore } from '@/stores/vault'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { toast } from '@/stores/toast'
import { vaultLs, vaultSetup, vaultMkdir, vaultDelete, vaultUpload, vaultExport, vaultMigrate, vaultRawUrl, vaultThumbUrl, vaultChangePassword, vaultRename, vaultMove, vaultCopy, vaultInfo, vaultZipUrl, type VaultEntry, type VaultInfo, type VaultMigratePlan } from '@/api/modules/vault'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'
import { useHotkeys } from '@/lib/hotkeys'
import { vaultCrumbPath, vaultRelFromCrumb } from '@/lib/vaultPath'

const vault = useVaultStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()

type ViewMode = 'list' | 'grid'
const LS_VIEW = 'linnas_vault_view'
function loadView(): ViewMode {
  try {
    return localStorage.getItem(LS_VIEW) === 'grid' ? 'grid' : 'list'
  } catch {
    return 'list'
  }
}

const path = ref('') // 相对保险箱根(""=根)
const entries = ref<VaultEntry[]>([])
const loading = ref(false)
const error = ref('')
const view = ref<ViewMode>(loadView())
const thumbFailed = ref(new Set<string>())

function setView(v: ViewMode) {
  view.value = v
  try {
    localStorage.setItem(LS_VIEW, v)
  } catch {
    /* 忽略存储失败 */
  }
}

const thumbable = (e: VaultEntry) => !e.isDir && ['video', 'image'].includes(fileKind(e.name)) && !thumbFailed.value.has(e.path)

// 初始化 / 解锁 / 改密表单
const pw = ref('')
const pw2 = ref('')
const busy = ref(false)
const pwErr = ref('')
const chpwOpen = ref(false)
const oldPw = ref('')
const newPw = ref('')

// 操作
const mkdirOpen = ref(false)
const mkdirName = ref('')
const delConfirm = ref<VaultEntry | null>(null)
const pickOpen = ref(false)
const exportItem = ref<VaultEntry | null>(null)
const fileInput = ref<HTMLInputElement | null>(null)
const migrateOpen = ref(false)
const migratePlan = ref<VaultMigratePlan | null>(null)
const migrating = ref(false)

onMounted(async () => {
  await vault.refreshStatus()
  if (vault.unlocked) await load()
})

watch(
  () => vault.unlocked,
  (u) => {
    if (u) void load()
    else entries.value = []
  },
)

// 注意:一级文件夹的相对路径是 "a"(无前导斜杠),必须拼成 /v/a;
// 之前写成 `/v${path}`,会得到 /va,面包屑因此识别不到保险箱里的文件夹。
const crumbPath = computed(() => vaultCrumbPath(path.value))

async function load() {
  loading.value = true
  error.value = ''
  try {
    entries.value = await vaultLs(vault.vt, path.value)
  } catch (e) {
    const msg = e instanceof Error ? e.message : '读取失败'
    if ((e as { status?: number }).status === 401) {
      vault.invalidate()
      toast('保险箱会话已过期,请重新解锁', 'err')
    } else {
      error.value = msg
    }
    entries.value = []
  } finally {
    loading.value = false
  }
}

function joinRel(name: string): string {
  return path.value ? `${path.value.replace(/\/$/, '')}/${name}` : name
}

/** 拖拽移动:拖动中的条目路径 + 当前悬停的目标文件夹 */
const dragPath = ref('')
const dropTarget = ref('')

function vItem(e: VaultEntry) {
  return {
    path: e.path,
    name: e.name,
    src: vaultRawUrl(vault.vt, e.path),
    download: vaultRawUrl(vault.vt, e.path, true),
    thumb: vaultThumbUrl(vault.vt, e.path, 160),
  }
}

function enter(e: VaultEntry) {
  if (e.isDir) {
    path.value = e.path
    void load()
    return
  }
  const kind = fileKind(e.name)
  if (kind === 'video') {
    const list = entries.value.filter((x) => !x.isDir && fileKind(x.name) === 'video').map(vItem)
    const idx = list.findIndex((x) => x.path === e.path)
    player.play(list, Math.max(0, idx), 'video')
    return
  }
  if (kind === 'image') {
    const list = entries.value.filter((x) => !x.isDir && fileKind(x.name) === 'image').map(vItem)
    const idx = list.findIndex((x) => x.path === e.path)
    viewer.show(list, Math.max(0, idx))
    return
  }
  // 其他类型(含音频):直接下载
  location.href = vaultRawUrl(vault.vt, e.path, true)
}

function onDragStart(e: VaultEntry, ev: DragEvent) {
  dragPath.value = e.path
  ev.dataTransfer?.setData('text/plain', e.path)
  if (ev.dataTransfer) ev.dataTransfer.effectAllowed = 'move'
}

function onDragEnd() {
  dragPath.value = ''
  dropTarget.value = ''
}

async function onDropFolder(target: VaultEntry, ev: DragEvent) {
  ev.preventDefault()
  const src = dragPath.value || ev.dataTransfer?.getData('text/plain') || ''
  dropTarget.value = ''
  dragPath.value = ''
  if (!src || src === target.path) return
  if (src.startsWith(target.path + '/')) {
    toast('不能移动到自身内部', 'err')
    return
  }
  try {
    const r = await vaultMove(vault.vt, [src], target.path)
    if (r.errors.length) toast(r.errors[0], 'err')
    else toast('已移动', 'ok')
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '移动失败', 'err')
  }
}

function goSeg(seg: string) {
  // 面包屑给的是 /v/... 虚拟路径;保险箱接口要的是相对根路径。
  path.value = vaultRelFromCrumb(seg)
  void load()
}

// ---------- 初始化 / 解锁 ----------
async function doSetup() {
  if (pw.value.length < 4) {
    pwErr.value = '密码至少 4 位'
    return
  }
  if (pw.value !== pw2.value) {
    pwErr.value = '两次输入的密码不一致'
    return
  }
  busy.value = true
  pwErr.value = ''
  try {
    await vaultSetup(pw.value)
    toast('保险箱已创建,请解锁', 'ok')
    pw.value = ''
    pw2.value = ''
    await vault.refreshStatus()
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '创建失败'
  } finally {
    busy.value = false
  }
}

async function doUnlock() {
  busy.value = true
  pwErr.value = ''
  try {
    await vault.unlock(pw.value)
    pw.value = ''
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '解锁失败'
  } finally {
    busy.value = false
  }
}

async function doChpw() {
  if (newPw.value.length < 4) {
    pwErr.value = '新密码至少 4 位'
    return
  }
  busy.value = true
  pwErr.value = ''
  try {
    await vaultChangePassword(oldPw.value, newPw.value)
    toast('密码已修改,请重新解锁', 'ok')
    chpwOpen.value = false
    oldPw.value = ''
    newPw.value = ''
    await vault.lock()
  } catch (e) {
    pwErr.value = e instanceof Error ? e.message : '修改失败'
  } finally {
    busy.value = false
  }
}

// ---------- 操作 ----------
async function startMigrate() {
  try {
    const r = (await vaultMigrate(vault.vt, false)) as VaultMigratePlan
    if (!r.files) {
      toast('没有需要加密的文件', 'ok')
      return
    }
    migratePlan.value = r
    migrateOpen.value = true
  } catch (e) {
    toast(e instanceof Error ? e.message : '扫描失败', 'err')
  }
}

async function doMigrate() {
  migrating.value = true
  try {
    const r = (await vaultMigrate(vault.vt, true)) as { migrated: number; failed: number; errors: string[] }
    if (r.failed) toast(`已加密 ${r.migrated} 个,失败 ${r.failed} 个:${r.errors[0] ?? ''}`, 'err')
    else toast(`已加密 ${r.migrated} 个文件`, 'ok')
    migrateOpen.value = false
    migratePlan.value = null
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '加密失败', 'err')
  } finally {
    migrating.value = false
  }
}

async function doMkdir() {
  const name = mkdirName.value.trim()
  if (!name) return
  try {
    await vaultMkdir(vault.vt, joinRel(name))
    mkdirOpen.value = false
    mkdirName.value = ''
    toast('已创建文件夹', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '创建失败', 'err')
  }
}

async function doDelete() {
  const e = delConfirm.value
  delConfirm.value = null
  if (!e) return
  try {
    await vaultDelete(vault.vt, e.path)
    toast('已删除', 'ok')
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '删除失败', 'err')
  }
}

function pickFiles() {
  fileInput.value?.click()
}
async function onFilesChosen(ev: Event) {
  const input = ev.target as HTMLInputElement
  const files = Array.from(input.files ?? [])
  input.value = ''
  if (files.length === 0) return
  let ok = 0
  for (const f of files) {
    try {
      await vaultUpload(vault.vt, path.value, f.name, f)
      ok++
    } catch (e) {
      toast(`${f.name}:${e instanceof Error ? e.message : '上传失败'}`, 'err')
    }
  }
  if (ok > 0) toast(`已上传 ${ok} 个文件`, 'ok')
  await load()
}

async function exportEntry(e: VaultEntry) {
  // 导出:选目标库目录(FolderPickModal 复用)
  exportItem.value = e
  pickOpen.value = true
}

async function onExportConfirm(dest: string) {
  const e = exportItem.value
  pickOpen.value = false
  if (!e) return
  try {
    const r = await vaultExport(vault.vt, [e.path], [e.name], dest)
    if (r.errors.length === 0) toast(`已导出到 ${dest}`, 'ok')
    else toast(`导出失败:${r.errors[0] ?? ''}`, 'err')
  } catch (err) {
    toast(err instanceof Error ? err.message : '导出失败', 'err')
  }
}

// ---------- 行菜单 / 重命名 / 详情 / 移动复制 ----------
const menuFor = ref<VaultEntry | null>(null)
const menuOpen = ref(false)
const menuPos = ref({ x: 0, y: 0 })
function openMenu(e: VaultEntry, ev: MouseEvent) {
  menuPos.value = { x: Math.min(ev.clientX, window.innerWidth - 170), y: Math.min(ev.clientY, window.innerHeight - 280) }
  menuFor.value = e
  menuOpen.value = true
}

const renameOpen = ref(false)
const renameValue = ref('')
async function doRename() {
  const e = menuFor.value
  const name = renameValue.value.trim()
  if (!e || !name) return
  try {
    await vaultRename(vault.vt, e.path, name)
    renameOpen.value = false
    toast('已重命名', 'ok')
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '重命名失败', 'err')
  }
}

const infoOpen = ref(false)
const infoData = ref<VaultInfo | null>(null)
async function openInfo(e: VaultEntry) {
  infoOpen.value = true
  infoData.value = null
  try {
    infoData.value = await vaultInfo(vault.vt, e.path)
  } catch {
    infoData.value = null
  }
}

const pickMode = ref<'move' | 'copy' | null>(null)
const pickPaths = ref<string[]>([])
const pickDir = ref('')
const pickDirs = ref<VaultEntry[]>([])
const pickLoading = ref(false)
const pickOpenVault = ref(false)

async function openPicker(mode: 'move' | 'copy', e: VaultEntry) {
  pickMode.value = mode
  pickPaths.value = [e.path]
  pickDir.value = ''
  pickOpenVault.value = true
  await loadPickDirs()
}
async function loadPickDirs() {
  pickLoading.value = true
  try {
    const all = await vaultLs(vault.vt, pickDir.value)
    pickDirs.value = all.filter((x) => x.isDir)
  } catch {
    pickDirs.value = []
  } finally {
    pickLoading.value = false
  }
}
function pickEnter(d: VaultEntry) {
  pickDir.value = d.path
  void loadPickDirs()
}
function pickUp() {
  pickDir.value = pickDir.value.includes('/') ? pickDir.value.slice(0, pickDir.value.lastIndexOf('/')) : ''
  void loadPickDirs()
}
async function confirmPick() {
  if (!pickMode.value || pickPaths.value.length === 0) return
  try {
    const fn = pickMode.value === 'move' ? vaultMove : vaultCopy
    const r = await fn(vault.vt, pickPaths.value, pickDir.value)
    if (r.errors.length) toast(r.errors[0], 'err')
    else toast(pickMode.value === 'move' ? '已移动' : '已复制', 'ok')
    pickOpenVault.value = false
    await load()
  } catch (err) {
    toast(err instanceof Error ? err.message : '操作失败', 'err')
  }
}

function menuSelect(key: string) {
  const e = menuFor.value
  menuOpen.value = false
  if (!e) return
  switch (key) {
    case 'open':
      enter(e)
      break
    case 'download':
      if (!e.isDir) location.href = vaultRawUrl(vault.vt, e.path, true)
      break
    case 'zip':
      location.href = vaultZipUrl(vault.vt, [e.path], e.name)
      break
    case 'rename':
      renameValue.value = e.name
      renameOpen.value = true
      break
    case 'move':
      void openPicker('move', e)
      break
    case 'copy':
      void openPicker('copy', e)
      break
    case 'export':
      if (!e.isDir) exportEntry(e)
      break
    case 'info':
      void openInfo(e)
      break
    case 'delete':
      delConfirm.value = e
      break
  }
}

// ---------- 键盘导航(↑↓/Enter/空格/Delete/Backspace/u/n/m/l/e/d) ----------
const cursor = ref(-1)

const vaultNavEnabled = computed(
  () =>
    vault.unlocked && !loading.value && entries.value.length > 0 &&
    !mkdirOpen.value && !renameOpen.value && !infoOpen.value && !pickOpenVault.value &&
    !chpwOpen.value && !migrateOpen.value && delConfirm.value === null && !menuOpen.value &&
    !player.open && !viewer.open,
)

function moveVaultCursor(delta: number) {
  const list = entries.value
  if (list.length === 0) return
  const base = cursor.value < 0 ? (delta > 0 ? -1 : 0) : cursor.value
  cursor.value = Math.max(0, Math.min(base + delta, list.length - 1))
  void nextTick(() => {
    document.querySelector('.vault .is-cursor')?.scrollIntoView({ block: 'nearest' })
  })
}

function vaultCursorEntry(): VaultEntry | null {
  return entries.value[cursor.value] ?? null
}

function vaultGoUp() {
  if (!path.value) return
  path.value = path.value.includes('/') ? path.value.slice(0, path.value.lastIndexOf('/')) : ''
  void load()
}

useHotkeys(
  () => ({
    ArrowDown: () => moveVaultCursor(1),
    ArrowUp: () => moveVaultCursor(-1),
    Home: () => moveVaultCursor(-entries.value.length),
    End: () => moveVaultCursor(entries.value.length),
    Enter: () => {
      const e = vaultCursorEntry()
      if (e) enter(e)
    },
    space: () => {
      const e = vaultCursorEntry()
      if (e) enter(e)
    },
    Delete: () => {
      const e = vaultCursorEntry()
      if (e) delConfirm.value = e
    },
    Backspace: () => {
      const e = vaultCursorEntry()
      if (e) delConfirm.value = e
    },
    u: () => vaultGoUp(),
    n: () => {
      mkdirOpen.value = true
    },
    m: () => {
      const e = vaultCursorEntry()
      if (e) void openPicker('move', e)
    },
    l: () => vault.lock(),
    e: () => {
      const e = vaultCursorEntry()
      if (e && !e.isDir) void exportEntry(e)
    },
    d: () => {
      const e = vaultCursorEntry()
      if (e) void openInfo(e)
    },
  }),
  { enabled: () => vaultNavEnabled.value },
)
</script>

<template>
  <div class="vault">
    <!-- 状态一:未初始化 -->
    <LnEmptyState v-if="vault.probed && !vault.exists" icon="lock" title="还没有创建保险箱" hint="保险箱文件以 .lvault 容器加密存储(AES-256-GCM),目录本身也隐藏;创建时请牢记密码,忘记后无法找回">
      <div class="vault__form">
        <LnField label="设置保险箱密码">
          <LnInput v-model="pw" type="password" placeholder="至少 4 位" />
        </LnField>
        <LnField label="确认密码">
          <LnInput v-model="pw2" type="password" placeholder="再输一次" @enter="doSetup" />
        </LnField>
        <p v-if="pwErr" class="vault__err">{{ pwErr }}</p>
        <LnBtn variant="primary" block :loading="busy" @click="doSetup">创建保险箱</LnBtn>
      </div>
    </LnEmptyState>

    <!-- 状态二:已锁 -->
    <LnEmptyState v-else-if="vault.exists && !vault.unlocked" icon="lock" title="保险箱已上锁" hint="输入密码解锁;解锁后 5 分钟无操作自动上锁(服务端 TTL)">
      <div class="vault__form">
        <LnField label="保险箱密码">
          <LnInput v-model="pw" type="password" placeholder="输入密码" @enter="doUnlock" />
        </LnField>
        <p v-if="pwErr" class="vault__err">{{ pwErr }}</p>
        <LnBtn variant="primary" block :loading="busy" @click="doUnlock">解锁</LnBtn>
      </div>
    </LnEmptyState>

    <!-- 状态三:已解锁 -->
    <template v-else>
      <div class="vault__bar">
        <Breadcrumb :path="crumbPath" :lib-name="'保险箱'" @navigate="goSeg" />
        <div class="vault__ops">
          <div class="vault__seg">
            <button class="vault__seg-btn" :class="{ 'vault__seg-btn--on': view === 'list' }" type="button" title="列表" @click="setView('list')"><LnIcon name="list" :size="15" /></button>
            <button class="vault__seg-btn" :class="{ 'vault__seg-btn--on': view === 'grid' }" type="button" title="网格" @click="setView('grid')"><LnIcon name="grid" :size="15" /></button>
          </div>
          <LnBtn variant="tonal" size="sm" icon="folder-plus" @click="mkdirOpen = true">新建文件夹</LnBtn>
          <LnBtn variant="primary" size="sm" icon="upload" @click="pickFiles">上传</LnBtn>
          <input ref="fileInput" type="file" multiple hidden @change="onFilesChosen">
          <LnBtn variant="tonal" size="sm" icon="lock" title="把保险箱里的旧明文文件加密" @click="startMigrate">加密</LnBtn>
          <LnBtn variant="tonal" size="sm" icon="unlock" @click="vault.lock()">上锁</LnBtn>
          <LnBtn variant="ghost" size="sm" icon="key" @click="chpwOpen = true">改密</LnBtn>
        </div>
      </div>

      <div v-if="error" class="vault__error">{{ error }}</div>
      <LnSpinner v-if="loading" class="vault__loading" />
      <LnEmptyState v-else-if="entries.length === 0" icon="lock" title="保险箱是空的" hint="上传文件,或以后从文件浏览导入" />

      <div v-else-if="view === 'list'" class="vault__list">
        <div
          v-for="e in entries"
          :key="e.path"
          class="vrow"
          :class="{ 'vrow--drop': dropTarget === e.path, 'is-cursor': entries.indexOf(e) === cursor }"
          draggable="true"
          @dragstart="onDragStart(e, $event)"
          @dragend="onDragEnd"
          @dragover.prevent="e.isDir && (dropTarget = e.path)"
          @dragleave="dropTarget = dropTarget === e.path ? '' : dropTarget"
          @drop="e.isDir && onDropFolder(e, $event)"
          @click="enter(e)"
        >
          <span v-if="thumbable(e)" class="vrow__thumb">
            <img :src="vaultThumbUrl(vault.vt, e.path)" loading="lazy" alt="" @error="thumbFailed.add(e.path)">
          </span>
          <span v-else class="vrow__ic"><LnIcon :name="fileIcon(e.name, e.isDir)" :size="17" /></span>
          <span class="vrow__name">{{ e.name }}</span>
          <span class="vrow__meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }} · {{ fmtTime(e.modTime) }}</span>
          <button class="vrow__more" type="button" title="更多" @click.stop="openMenu(e, $event)">
            <LnIcon name="list" :size="15" />
          </button>
        </div>
      </div>

      <!-- 网格视图:正方形缩略图卡片 -->
      <div v-else class="vault__grid">
        <div
          v-for="e in entries"
          :key="e.path"
          class="vcard"
          :class="{ 'vcard--drop': dropTarget === e.path, 'is-cursor': entries.indexOf(e) === cursor }"
          draggable="true"
          @dragstart="onDragStart(e, $event)"
          @dragend="onDragEnd"
          @dragover.prevent="e.isDir && (dropTarget = e.path)"
          @dragleave="dropTarget = dropTarget === e.path ? '' : dropTarget"
          @drop="e.isDir && onDropFolder(e, $event)"
          @click="enter(e)"
        >
          <div class="vcard__thumb">
            <img v-if="thumbable(e)" :src="vaultThumbUrl(vault.vt, e.path)" loading="lazy" alt="" @error="thumbFailed.add(e.path)">
            <LnIcon v-else :name="fileIcon(e.name, e.isDir)" :size="32" />
            <button class="vcard__more" type="button" title="更多" @click.stop="openMenu(e, $event)">
              <LnIcon name="list" :size="15" />
            </button>
          </div>
          <div class="vcard__label">
            <span class="vcard__name" :title="e.name">{{ e.name }}</span>
            <span class="vcard__meta">{{ e.isDir ? '文件夹' : fmtSize(e.size) }}</span>
          </div>
        </div>
      </div>

      <!-- 行菜单 -->
      <Teleport to="body">
        <div v-if="menuOpen" class="vault__mask" @click="menuOpen = false">
          <div class="vault__menu" :style="{ left: `${menuPos.x}px`, top: `${menuPos.y}px` }">
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('open')">
              <LnIcon name="play" :size="15" />打开
            </button>
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('download')">
              <LnIcon name="download" :size="15" />下载
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('zip')">
              <LnIcon name="archive" :size="15" />打包下载
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('rename')">
              <LnIcon name="edit" :size="15" />重命名
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('move')">
              <LnIcon name="move" :size="15" />移动到…
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('copy')">
              <LnIcon name="copy" :size="15" />复制到…
            </button>
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('export')">
              <LnIcon name="download" :size="15" />导出到存储库
            </button>
            <button class="vault__menu-item" type="button" @click.stop="menuSelect('info')">
              <LnIcon name="info" :size="15" />详情
            </button>
            <button class="vault__menu-item vault__menu-item--danger" type="button" @click.stop="menuSelect('delete')">
              <LnIcon name="trash" :size="15" />删除
            </button>
          </div>
        </div>
      </Teleport>
    </template>

    <!-- 新建文件夹 -->
    <LnModal v-model="mkdirOpen" title="新建文件夹" width="380px">
      <LnField label="名称">
        <LnInput v-model="mkdirName" placeholder="输入文件夹名称" @enter="doMkdir" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="mkdirOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!mkdirName.trim()" @click="doMkdir">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 删除确认 -->
    <LnModal :model-value="delConfirm !== null" title="确认删除" width="400px" @update:model-value="delConfirm = null">
      <p class="vault__confirm">将<b>彻底删除</b>保险箱中的「{{ delConfirm?.name }}」,不可恢复。确定?</p>
      <template #footer>
        <LnBtn variant="ghost" @click="delConfirm = null">取消</LnBtn>
        <LnBtn variant="danger" @click="doDelete">删除</LnBtn>
      </template>
    </LnModal>

    <!-- 重命名 -->
    <LnModal v-model="renameOpen" title="重命名" width="380px">
      <LnField label="名称">
        <LnInput v-model="renameValue" placeholder="输入新名称" @enter="doRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!renameValue.trim()" @click="doRename">确定</LnBtn>
      </template>
    </LnModal>

    <!-- 详情 -->
    <LnModal v-model="infoOpen" title="详情" width="420px">
      <div v-if="infoData" class="vault__info">
        <div><span>名称</span><b>{{ infoData.name }}</b></div>
        <div><span>路径</span><b>/{{ infoData.path }}</b></div>
        <div><span>类型</span><b>{{ infoData.isDir ? '文件夹' : infoData.kind }}</b></div>
        <div><span>大小</span><b>{{ fmtSize(infoData.size) }}</b></div>
        <div v-if="infoData.isDir"><span>文件数</span><b>{{ infoData.fileCount ?? 0 }}</b></div>
        <div><span>修改时间</span><b>{{ fmtTime(infoData.modTime) }}</b></div>
        <div><span>存储</span><b>{{ infoData.encrypted ? '加密容器 (.lvault)' : '旧明文' }}</b></div>
      </div>
      <LnSpinner v-else />
      <template #footer>
        <LnBtn variant="primary" @click="infoOpen = false">关闭</LnBtn>
      </template>
    </LnModal>

    <!-- 移动 / 复制到保险箱内的文件夹 -->
    <LnModal v-model="pickOpenVault" :title="pickMode === 'move' ? '移动到…' : '复制到…'" width="440px">
      <div class="vault__pickbar">
        <LnBtn variant="ghost" size="sm" icon="prev" :disabled="!pickDir" @click="pickUp">上一级</LnBtn>
        <span class="vault__pickpath">{{ pickDir ? `/${pickDir}` : '/ (保险箱根目录)' }}</span>
      </div>
      <div class="vault__picklist">
        <LnSpinner v-if="pickLoading" />
        <p v-else-if="pickDirs.length === 0" class="vault__confirm">当前目录下没有子文件夹,可直接确认操作。</p>
        <button v-for="d in pickDirs" :key="d.path" class="vault__pickitem" type="button" @click="pickEnter(d)">
          <LnIcon name="folder" :size="15" />
          <span>{{ d.name }}</span>
          <LnIcon name="next" :size="13" />
        </button>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="pickOpenVault = false">取消</LnBtn>
        <LnBtn variant="primary" @click="confirmPick">{{ pickMode === 'move' ? '移动到这里' : '复制到这里' }}</LnBtn>
      </template>
    </LnModal>

    <!-- 改密 -->
    <LnModal v-model="chpwOpen" title="修改保险箱密码" width="380px">
      <div class="vault__form">
        <LnField label="当前密码">
          <LnInput v-model="oldPw" type="password" />
        </LnField>
        <LnField label="新密码">
          <LnInput v-model="newPw" type="password" placeholder="至少 4 位" />
        </LnField>
        <p v-if="pwErr" class="vault__err">{{ pwErr }}</p>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="chpwOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="busy" @click="doChpw">修改</LnBtn>
      </template>
    </LnModal>

    <!-- 加密旧文件 -->
    <LnModal v-model="migrateOpen" title="加密现有文件" width="420px">
      <p class="vault__confirm">
        将把保险箱中的 <b>{{ migratePlan?.files ?? 0 }}</b> 个文件(共 {{ fmtSize(migratePlan?.bytes ?? 0) }})加密为 .lvault 容器。
        其中旧明文 {{ migratePlan?.plaintext ?? 0 }} 个、旧容器 {{ migratePlan?.legacyContainers ?? 0 }} 个。
        <br><br>迁移会删除旧文件,过程中请不要关闭服务。确定继续?
      </p>
      <template #footer>
        <LnBtn variant="ghost" @click="migrateOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="migrating" @click="doMigrate">开始加密</LnBtn>
      </template>
    </LnModal>

    <!-- 导出目标选择 -->
    <FolderPickModal :open="pickOpen" @update:open="pickOpen = $event" @confirm="onExportConfirm" />
  </div>
</template>

<style scoped>
/* 键盘光标 */
.is-cursor {
  outline: 2px solid var(--l-primary);
  outline-offset: -2px;
  border-radius: var(--radius-md);
}
.vault { display: flex; flex-direction: column; gap: var(--sp-3); }
.vault__form {
  width: min(320px, 100%);
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  text-align: left;
}
.vault__err { font-size: var(--fs-sm); color: var(--l-danger); }
.vault__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  flex-wrap: wrap;
}
.vault__ops { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }
.vault__seg { display: inline-flex; background: var(--l-surface-high); border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-md); overflow: hidden; }
.vault__seg-btn { width: 34px; height: 30px; display: inline-flex; align-items: center; justify-content: center; color: var(--l-text-dim); }
.vault__seg-btn--on { background: var(--l-primary); color: var(--l-on-primary); }
.vault__error { font-size: var(--fs-sm); color: var(--l-danger); }
.vault__loading { align-self: center; margin: var(--sp-8) 0; }
.vault__list { display: flex; flex-direction: column; gap: 2px; }
.vrow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 46px;
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
  cursor: pointer;
}
.vrow:hover { background: var(--l-surface-high); }
.vrow__thumb { width: 40px; height: 40px; flex: none; border-radius: var(--radius-sm); overflow: hidden; background: var(--l-surface-high); }
.vrow__thumb img { width: 100%; height: 100%; object-fit: cover; display: block; }
.vrow__ic { color: var(--l-text-dim); display: inline-flex; flex: none; width: 40px; justify-content: center; }
.vrow__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-md);
}
.vrow__meta { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.vrow__more {
  flex: none;
  width: 28px;
  height: 28px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
}
.vrow__more:hover { color: var(--l-text); background: var(--l-outline); }

/* 网格:方块卡片 */
.vault__grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(150px, 1fr)); gap: var(--sp-3); }
.vcard {
  display: flex;
  flex-direction: column;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  overflow: hidden;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), transform var(--dur-fast) var(--ease);
}
.vcard:hover { border-color: var(--l-primary); transform: translateY(-2px); }
.vcard__thumb { position: relative; aspect-ratio: 1 / 1; display: flex; align-items: center; justify-content: center; background: var(--l-surface-high); color: var(--l-text-dim); overflow: hidden; }
.vcard__thumb img { position: absolute; inset: 0; width: 100%; height: 100%; object-fit: cover; }
.vcard__more {
  position: absolute;
  top: 6px;
  right: 6px;
  display: inline-flex;
  padding: 4px;
  border-radius: var(--radius-sm);
  background: color-mix(in srgb, var(--l-ink) 45%, transparent);
  color: var(--l-text);
}
.vcard__label { padding: var(--sp-2); display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.vcard__name { font-size: var(--fs-sm); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vcard__meta { font-size: var(--fs-xs); color: var(--l-text-dim); }

.vault__mask { position: fixed; inset: 0; z-index: 1100; }
.vault__menu {
  position: fixed;
  min-width: 160px;
  padding: var(--sp-1);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  box-shadow: 0 8px 28px color-mix(in srgb, var(--l-ink) 40%, transparent);
}
.vault__menu-item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  min-height: 36px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.vault__menu-item:hover { background: var(--l-surface-high); }
.vault__menu-item--danger { color: var(--l-danger); }
.vault__confirm { font-size: var(--fs-sm); color: var(--l-text-dim); }
.vault__confirm b { color: var(--l-danger); }

/* 拖拽移动高亮 */
.vrow--drop,
.vcard--drop {
  border-color: var(--l-primary) !important;
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
}

/* 详情 */
.vault__info { display: flex; flex-direction: column; gap: var(--sp-2); }
.vault__info > div { display: flex; gap: var(--sp-3); font-size: var(--fs-sm); }
.vault__info span { flex: none; width: 72px; color: var(--l-text-dim); }
.vault__info b { font-weight: 500; word-break: break-all; }

/* 移动到 / 复制到 文件夹选择 */
.vault__pickbar { display: flex; align-items: center; gap: var(--sp-2); margin-bottom: var(--sp-2); }
.vault__pickpath { font-size: var(--fs-sm); color: var(--l-text-dim); word-break: break-all; }
.vault__picklist { max-height: 260px; overflow: auto; display: flex; flex-direction: column; gap: 2px; }
.vault__pickitem {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  min-height: 38px;
  padding: 0 var(--sp-2);
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  text-align: left;
}
.vault__pickitem span { flex: 1; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.vault__pickitem:hover { background: var(--l-surface-high); }
</style>
