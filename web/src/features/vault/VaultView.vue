<script setup lang="ts">
// 隐私保险箱:未初始化 → 设置密码;已锁 → 解锁;已解锁 → 浏览 / 上传 / 新建 / 删除 / 导入 / 导出 / 改密 / 上锁。
// 说明:保险箱是「隐藏目录 + 密码」而非加密;媒体预览直接以 vault raw 链接打开新标签页。
import { computed, onMounted, ref, watch } from 'vue'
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
import { toast } from '@/stores/toast'
import { vaultLs, vaultSetup, vaultMkdir, vaultDelete, vaultUpload, vaultExport, vaultMigrate, vaultRawUrl, vaultThumbUrl, vaultChangePassword, type VaultEntry, type VaultMigratePlan } from '@/api/modules/vault'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'

const vault = useVaultStore()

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

const crumbPath = computed(() => (path.value ? `/v${path.value}` : '/v'))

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

function enter(e: VaultEntry) {
  if (e.isDir) {
    path.value = e.path
    void load()
    return
  }
  // 媒体直接新标签打开(vault raw 支持 Range);其他提示下载
  window.open(vaultRawUrl(vault.vt, e.path), '_blank')
}

function goSeg(seg: string) {
  path.value = seg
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
    else toast(`导出失败:${r.errors[0]?.msg ?? ''}`, 'err')
  } catch (err) {
    toast(err instanceof Error ? err.message : '导出失败', 'err')
  }
}

function rowMenu(e: VaultEntry) {
  // 简化:文件显示 导出/删除;目录显示 删除
  menuFor.value = e
  menuOpen.value = true
}
const menuFor = ref<VaultEntry | null>(null)
const menuOpen = ref(false)
const menuPos = ref({ x: 0, y: 0 })
function openMenu(e: VaultEntry, ev: MouseEvent) {
  menuPos.value = { x: Math.min(ev.clientX, window.innerWidth - 150), y: ev.clientY }
  rowMenu(e)
}
async function menuSelect(key: string) {
  const e = menuFor.value
  menuOpen.value = false
  if (!e) return
  if (key === 'export' && !e.isDir) exportEntry(e)
  else if (key === 'delete') delConfirm.value = e
}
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
        <Breadcrumb :path="crumbPath" :lib-name="'保险箱'" @navigate="(vp) => goSeg(vp.replace(/^\/v/, ''))" />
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
        <div v-for="e in entries" :key="e.path" class="vrow" @click="enter(e)">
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
        <div v-for="e in entries" :key="e.path" class="vcard" @click="enter(e)">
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
            <button v-if="menuFor && !menuFor.isDir" class="vault__menu-item" type="button" @click.stop="menuSelect('export')">
              <LnIcon name="download" :size="15" />导出到存储库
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
</style>
