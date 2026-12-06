<script setup lang="ts">
// 合集 / 收藏夹 详情页:打开后直接浏览其中的文件与文件夹。
// 这两个容器都是「按 vpath 归组」,条目可能分散在不同存储库与不同目录,
// 因此元信息由服务端按 vpath 直接解析(/api/collections/entries、/api/favfolders/entries)。
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnField from '@/components/ui/LnField.vue'
import { collectionAddEntries, collectionDelete, collectionEntries, collectionRename, collectionRemoveEntries } from '@/api/modules/collection'
import ComboAddModal from './ComboAddModal.vue'
import { ls, rawDownloadUrl } from '@/api/modules/files'
import type { FolderEntryMeta } from '@/api/modules/favorites'
import { useFavFolderStore } from '@/stores/favfolder'
import { useBrowseStore } from '@/stores/browse'
import { usePlayerStore, useImageViewerStore } from '@/stores/player'
import { useAppStore } from '@/stores/app'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import { fileIcon, fileKind, fmtSize, fmtTime } from '@/lib/format'

type ComboKind = 'collection' | 'favfolder'

const props = withDefaults(
  defineProps<{
    /** 嵌入到「我的收藏 / 我的合集」里时,不用路由参数,并隐藏页面级留白。
     *  批 0 调用契约:BrowseView 只负责设 drill ref 与清 ref,不碰路由;
     *  本组件自己 load entries、自己发 back / changed 事件。 */
    embedded?: boolean
    kindProp?: ComboKind
    idProp?: string
    nameProp?: string
  }>(),
  { embedded: false, kindProp: 'collection', idProp: '', nameProp: '' },
)
const emit = defineEmits<{ (e: 'back'): void; (e: 'changed'): void }>()

const route = useRoute()
const router = useRouter()
const favStore = useFavFolderStore()
const browse = useBrowseStore()
const player = usePlayerStore()
const viewer = useImageViewerStore()
const app = useAppStore()

const kind = computed<ComboKind>(() => (props.embedded ? props.kindProp : route.query.kind === 'favfolder' ? 'favfolder' : 'collection'))
const id = computed(() => (props.embedded ? props.idProp : String(route.query.id ?? '')))
const name = ref(props.embedded ? props.nameProp : String(route.query.name ?? ''))

const entries = ref<FolderEntryMeta[]>([])
const loading = ref(false)
const error = ref('')
const filter = ref('')
const selected = ref(new Set<string>())
const renameOpen = ref(false)
const renameValue = ref('')
const renameBusy = ref(false)
const addOpen = ref(false)

/** embedded 下的页内目录栈:只换本组件列表,绝不 push 路由,全程保住 scope 深链与双高亮。 */
interface DirEntry {
  vpath: string
  name: string
  isDir: boolean
  size: number
  modTime: number
}
const dirStack = ref<string[]>([])
const dirEntries = ref<DirEntry[]>([])
const dirLoading = ref(false)
const dirError = ref('')
/** ls 明确返回 exists=false 时与「目录真的为空」区分开,避免把失效路径说成空文件夹。 */
const dirExists = ref(true)
const inDir = computed(() => props.embedded && dirStack.value.length > 0)
const currentDir = computed(() => dirStack.value[dirStack.value.length - 1] ?? '')

/**
 * 把合集/收藏夹里保存的路径归一成 /libN/... 虚拟路径。
 * 历史数据可能是 Windows 绝对路径(盘符大小写、尾斜杠都可能不同),也可能是
 * 少了前导斜杠的虚拟路径;两种都要兜住,否则 /api/ls 拿不到目标目录 → 点文件夹进不去。
 */
function toVPath(p: string): string {
  const raw = (p || '').replace(/\\/g, '/').replace(/\/{2,}/g, '/')
  const trimmed = raw.replace(/\/+$/, '')
  if (!trimmed) return ''
  // 盘符绝对路径:按存储库根做不区分大小写的映射。
  if (/^[A-Za-z]:\//.test(trimmed)) {
    const lower = trimmed.toLowerCase()
    for (const l of app.libs) {
      const root = (l.path || '').replace(/\\/g, '/').replace(/\/+$/, '').toLowerCase()
      if (!root) continue
      if (lower === root) return `/${l.id}`
      if (lower.startsWith(root + '/')) return `/${l.id}/${trimmed.slice(root.length + 1)}`
    }
    return trimmed
  }
  // 已是虚拟路径:补齐前导斜杠,并去掉尾斜杠(ls 目标不能带尾斜杠)。
  return trimmed.startsWith('/') ? trimmed : `/${trimmed}`
}

const isGrid = computed(() => browse.mode === 'grid')
const existingPaths = computed(() => entries.value.map((e) => e.vpath))
const scopeKey = computed(() => (kind.value === 'favfolder' ? 'favorites' : 'collections'))
const kindLabel = computed(() => (kind.value === 'favfolder' ? '收藏夹' : '合集'))

const shown = computed(() => {
  const kw = filter.value.trim().toLowerCase()
  if (!kw) return entries.value
  return entries.value.filter((e) => e.name.toLowerCase().includes(kw) || e.vpath.toLowerCase().includes(kw))
})
const allSelected = computed(() => shown.value.length > 0 && shown.value.every((e) => selected.value.has(e.vpath)))
const missingCount = computed(() => entries.value.filter((e) => e.missing).length)

async function load() {
  if (!id.value) {
    error.value = '缺少 id'
    return
  }
  loading.value = true
  error.value = ''
  try {
    if (kind.value === 'favfolder') {
      const r = await favStore.entries(id.value)
      name.value = r.name || name.value
      entries.value = r.entries ?? []
    } else {
      const r = await collectionEntries(id.value)
      name.value = r.name || name.value
      entries.value = r.entries ?? []
    }
    selected.value = new Set()
  } catch (e) {
    error.value = e instanceof Error ? e.message : '加载失败'
  } finally {
    loading.value = false
  }
}
onMounted(load)
watch(
  () => [kind.value, id.value],
  () => {
    // 不卸载组件就切到另一个合集/收藏夹:先把页内目录栈清回根,否则会看到上一个容器的子目录。
    dirRoot()
    void load()
  },
)
// embedded 下父组件可能不卸载组件就切换到另一个收藏夹/合集:名称要跟着 props 走,
// 否则在下一次 load 返回前会短暂显示上一个容器的名字。
watch(
  () => props.nameProp,
  (v) => {
    if (props.embedded && v) name.value = v
  },
)

const libName = (libId: string) => app.libs.find((l) => l.id === libId)?.name ?? libId

function toggleSelect(vpath: string) {
  const next = new Set(selected.value)
  if (next.has(vpath)) next.delete(vpath)
  else next.add(vpath)
  selected.value = next
}
function toggleAll() {
  if (allSelected.value) selected.value = new Set()
  else selected.value = new Set(shown.value.map((e) => e.vpath))
}

function parentPath(vpath: string): { lib: string; path: string } {
  const parts = vpath.split('/').filter(Boolean)
  const lib = parts[0] ?? ''
  const dirs = parts.slice(1, -1)
  return { lib, path: '/' + dirs.join('/') }
}

/** 单击打开:目录进所在目录;图片/视频/音乐走各自播放器;其它类型走下载。 */
function open(e: FolderEntryMeta) {
  if (e.missing) {
    toast('这个条目已不存在(可能被移动或删除)', 'err')
    return
  }
  if (e.isDir || e.kind === 'dir') {
    goDir({ vpath: toVPath(e.vpath) })
    return
  }
  const k = fileKind(e.name)
  const list = shown.value
    .filter((x) => !x.isDir && fileKind(x.name) === k)
    .map((x) => ({ path: toVPath(x.vpath), name: x.name }))
  const idx = Math.max(0, list.findIndex((x) => x.path === toVPath(e.vpath)))
  if (k === 'image') viewer.show(list, idx)
  else if (k === 'video') player.play(list, idx, 'video')
  // 音乐也在当前页播放(播放器弹窗),不再跳到 /music 页面。
  else if (k === 'audio') player.play(list, idx, 'audio')
  else {
    window.open(rawDownloadUrl(e.vpath), '_blank', 'noopener')
  }
}

function goDir(e: { vpath: string }) {
  // embedded(在 BrowseView 的 scope 内):保持 ?scope= 不变,页内展开子目录。
  // 独立 /combo 页才跳文件浏览,保留 combo.spec.ts 既有契约。
  if (props.embedded) {
    void openDir(e.vpath)
    return
  }
  const p = parentPath(e.vpath)
  router.push({ path: '/browse', query: { lib: p.lib, path: e.vpath } })
}

/** 拉一页子项填进 embedded 目录视图(旧 collDrillFolder 的页内展开语义)。 */
async function loadDirEntries(vpath: string): Promise<void> {
  const target = toVPath(vpath)
  dirLoading.value = true
  dirError.value = ''
  dirEntries.value = []
  dirExists.value = true
  if (!target) {
    dirExists.value = false
    dirError.value = '这个条目的路径为空,可能已被移动或删除'
    dirLoading.value = false
    return
  }
  try {
    const res = await ls(target, { limit: 500 })
    dirExists.value = res.exists !== false
    const base = toVPath(res.path || target).replace(/\/+$/, '')
    dirEntries.value = (res.entries ?? []).map((it) => ({
      // 用 ls 回包的 path 做基准,避免服务端对别名路径归一后我们拼错子路径。
      vpath: `${base}/${it.name}`,
      name: it.name,
      isDir: !!it.isDir,
      size: it.size ?? 0,
      // 老接口可能写 mtime,统一兼容,免得元信息显示成 1970。
      modTime: it.modTime ?? ((it as unknown as { mtime?: number }).mtime ?? 0),
    }))
  } catch (e) {
    dirError.value = e instanceof Error ? e.message : '目录读取失败'
  } finally {
    dirLoading.value = false
  }
}

async function openDir(vpath: string): Promise<void> {
  const target = toVPath(vpath)
  if (!target) {
    toast('这个条目的路径已失效', 'err')
    return
  }
  dirStack.value = [...dirStack.value, target]
  filter.value = ''
  await loadDirEntries(target)
}

/** 目录读取失败后的重试:不丢目录栈,用户不用退回合集根重新点。 */
function retryDir(): void {
  const target = currentDir.value
  if (target) void loadDirEntries(target)
}

/** 返回上一级;已在第一级则清回合集根。 */
function dirUp(): void {
  if (!dirStack.value.length) return
  dirStack.value = dirStack.value.slice(0, -1)
  const vpath = currentDir.value
  if (!vpath) {
    dirRoot()
    return
  }
  void loadDirEntries(vpath)
}

function dirRoot(): void {
  dirStack.value = []
  dirEntries.value = []
  dirError.value = ''
  dirLoading.value = false
  dirExists.value = true
}

/** embedded 目录里的文件:媒体原地播/看,其它走下载;不离开当前 scope。 */
function openDirEntry(it: DirEntry): void {
  if (it.isDir) {
    void openDir(it.vpath)
    return
  }
  const k = fileKind(it.name)
  if (!['image', 'video', 'audio'].includes(k)) {
    window.open(rawDownloadUrl(it.vpath), '_blank', 'noopener')
    return
  }
  const list = dirEntries.value
    .filter((x) => !x.isDir && fileKind(x.name) === k)
    .map((x) => ({ path: x.vpath, name: x.name }))
  const idx = Math.max(0, list.findIndex((x) => x.path === it.vpath))
  if (!list.length) return
  if (k === 'image') viewer.show(list, idx)
  else player.play(list, idx, k === 'audio' ? 'audio' : 'video')
}

function goBack() {
  // 页内目录里时左上角先退回上级;到根后再点才回 scope 列表。
  if (props.embedded && inDir.value) {
    dirUp()
    return
  }
  if (props.embedded) {
    emit('back')
    return
  }
  router.push({ path: '/browse', query: { scope: scopeKey.value } })
}

function renameOpenDialog() {
  renameValue.value = name.value
  renameOpen.value = true
}
async function submitRename() {
  const v = renameValue.value.trim()
  if (!v || renameBusy.value) return
  renameBusy.value = true
  try {
    if (kind.value === 'favfolder') await favStore.rename(id.value, v)
    else await collectionRename(id.value, v)
    name.value = v
    renameOpen.value = false
    // 嵌入模式下父级列表的标题/计数可能缓存了旧名称,统一发 changed 让它刷新。
    emit('changed')
    toast(`已重命名为「${v}」`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '重命名失败', 'err')
  } finally {
    renameBusy.value = false
  }
}

async function removeSelected() {
  const list = Array.from(selected.value)
  if (!list.length) return
  if (!(await askConfirm(`从${kindLabel.value}「${name.value}」中移除 ${list.length} 项?(不会删除文件)`))) return
  try {
    if (kind.value === 'favfolder') await favStore.removeEntries(id.value, list)
    else await collectionRemoveEntries(id.value, list)
    toast(`已移除 ${list.length} 项`, 'ok')
    emit('changed')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '移除失败', 'err')
  }
}

async function addEntries(vpaths: string[]) {
  if (!vpaths.length) return
  try {
    if (kind.value === 'favfolder') await favStore.addEntries(id.value, vpaths)
    else await collectionAddEntries(id.value, vpaths)
    toast(`已加入 ${vpaths.length} 项`, 'ok')
    emit('changed')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '加入失败', 'err')
  }
}

async function removeOne(e: FolderEntryMeta) {
  // 单条移除也不允许「hover 一个裸 X 就误删」:统一走确认框。
  const ok = await askConfirm({
    title: `从${kindLabel}移除`,
    text: `将「${e.name}」从「${name.value}」中移除,原文件不会被删除。`,
    confirmText: '移除',
  })
  if (!ok) return
  try {
    if (kind.value === 'favfolder') await favStore.removeEntries(id.value, [e.vpath])
    else await collectionRemoveEntries(id.value, [e.vpath])
    entries.value = entries.value.filter((x) => x.vpath !== e.vpath)
    selected.value = new Set(Array.from(selected.value).filter((v) => v !== e.vpath))
    toast('已移除', 'ok')
    emit('changed')
  } catch (err) {
    toast(err instanceof Error ? err.message : '移除失败', 'err')
  }
}

/** 工具栏「取消选择」:文字按钮,明确表达只清选中、不动数据。 */
function clearSelection(): void {
  selected.value = new Set()
}

async function deleteCombo() {
  if (!(await askConfirm(`删除${kindLabel.value}「${name.value}」?(只删除分组,文件本身不受影响)`))) return
  try {
    if (kind.value === 'favfolder') await favStore.remove(id.value)
    else await collectionDelete(id.value)
    toast(`已删除${kindLabel.value}「${name.value}」`, 'ok')
  emit('changed')
    goBack()
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}
</script>

<template>
  <div class="combo" :class="{ 'combo--embedded': props.embedded }" data-testid="combo-root">
    <!-- embedded:返回、标题、筛选、批量、操作全部 Teleport 到 BrowseView 顶部工具条;
         内容区只留内容,不再出现「标题一行 + 操作一行」的额外堆叠。 -->
    <Teleport to="#browse-combo-slot" :disabled="!props.embedded" defer>
      <div class="combo__toolbar" :class="{ 'combo__toolbar--embedded': props.embedded }">
        <div class="combo__lead">
          <button
            class="combo__back"
            type="button"
            data-testid="combo-back"
            :title="inDir ? '返回上级目录' : `返回我的${scopeKey === 'favorites' ? '收藏' : '合集'}`"
            @click="goBack"
          >
            <LnIcon name="chevron-left" :size="16" />
          </button>
          <div class="combo__txt">
            <h1 class="combo__title" data-testid="combo-title">{{ name || kindLabel }}</h1>
            <p class="combo__sub">
              {{ kindLabel }} · {{ entries.length }} 项<span v-if="missingCount"> · {{ missingCount }} 项已失效</span>
            </p>
          </div>
        </div>

        <!-- 统一工具条:所有控件同一高度/圆角/描边,危险操作只用文字降权,不用裸 X。 -->
        <div v-if="!inDir" class="combo__ops">
          <label class="combo__all combo__tbtn" data-testid="combo-select-all-label">
            <input type="checkbox" :checked="allSelected" data-testid="combo-select-all" @change="toggleAll">
            全选
          </label>
          <template v-if="selected.size">
            <span class="combo__sel combo__tbtn">已选 {{ selected.size }} 项</span>
            <button
              type="button"
              class="combo__tbtn combo__tbtn--text"
              data-testid="combo-clear-selection"
              @click="clearSelection"
            >取消选择</button>
            <button
              type="button"
              class="combo__tbtn combo__tbtn--danger"
              data-testid="combo-remove"
              @click="removeSelected"
            >从{{ kindLabel }}移除</button>
          </template>
          <LnInput v-model="filter" class="combo__filter" placeholder="筛选名称或路径…" />
          <div v-if="!embedded" class="combo__seg">
            <button type="button" :class="{ on: !isGrid }" data-testid="combo-list" @click="browse.setPrefs({ mode: 'list' })">列表</button>
            <button type="button" :class="{ on: isGrid }" data-testid="combo-grid" @click="browse.setPrefs({ mode: 'grid' })">网格</button>
          </div>
          <button
            type="button"
            class="combo__tbtn combo__tbtn--primary"
            data-testid="combo-add"
            @click="addOpen = true"
          ><LnIcon name="plus" :size="14" />添加内容</button>
          <button type="button" class="combo__tbtn combo__tbtn--text" @click="renameOpenDialog">重命名</button>
          <button type="button" class="combo__tbtn combo__tbtn--text combo__tbtn--danger-text" @click="deleteCombo">删除{{ kindLabel }}</button>
          <button
            type="button"
            class="combo__tbtn combo__tbtn--text"
            title="刷新"
            data-testid="combo-refresh"
            @click="load()"
          >刷新</button>
        </div>

        <div v-if="inDir" class="combo__dirhead" data-testid="combo-dir-head">
          <button class="combo__dirback" type="button" data-testid="combo-dir-up" @click="dirUp">返回上级</button>
          <button class="combo__dirback" type="button" data-testid="combo-dir-root" @click="dirRoot">返回{{ kindLabel }}</button>
          <span class="combo__dirpath" :title="currentDir">{{ currentDir }}</span>
          <button
            v-if="dirError"
            class="combo__dirback"
            type="button"
            data-testid="combo-dir-retry"
            @click="retryDir"
          >重试</button>
        </div>
      </div>
    </Teleport>

    <!-- embedded 目录内:只换本组件列表,全程不改路由、不丢 scope 高亮 -->
    <template v-if="inDir">
      <LnSpinner v-if="dirLoading && !dirEntries.length" class="combo__loading" />
      <div v-else-if="dirError" class="combo__error">{{ dirError }}</div>
      <LnEmptyState
        v-else-if="!dirEntries.length"
        compact
        :icon="dirExists ? 'folder' : 'info'"
        :title="dirExists ? '这个文件夹是空的' : '路径已失效'"
        :hint="dirExists ? '返回上级或返回' + kindLabel + '继续浏览其它条目' : '该文件夹可能已被移动或删除,返回' + kindLabel + '重新添加'"
      />
      <div v-else class="combo__body" :class="{ 'combo__body--grid': isGrid }" data-testid="combo-dir-body">
        <div
          v-for="it in dirEntries"
          :key="it.vpath"
          class="crow"
          data-testid="combo-dir-entry"
          :data-vpath="it.vpath"
        >
          <span class="crow__ic" :data-kind="it.isDir ? 'dir' : fileKind(it.name)">
            <LnIcon :name="it.isDir ? 'folder' : fileIcon(it.name, false)" :size="17" />
          </span>
          <button class="crow__main" type="button" :title="it.vpath" @click="openDirEntry(it)">
            <span class="crow__nm">{{ it.name }}</span>
            <span class="crow__meta">{{ it.isDir ? '文件夹' : `${fileKind(it.name)} · ${fmtSize(it.size)} · ${fmtTime(it.modTime)}` }}</span>
          </button>
        </div>
      </div>
    </template>
    <template v-else>
      <LnSpinner v-if="loading && entries.length === 0" class="combo__loading" />
      <div v-else-if="error" class="combo__error">{{ error }}</div>
      <LnEmptyState
        v-else-if="shown.length === 0"
        icon="film"
        :title="filter ? '没有匹配的条目' : `${kindLabel}还是空的`"
        :hint="filter ? '换个关键词试试' : '在文件浏览里勾选文件或文件夹,加入这个' + kindLabel"
      />
      <div v-else class="combo__body" :class="{ 'combo__body--grid': isGrid }">
        <div
          v-for="e in shown"
          :key="e.vpath"
          class="crow"
          :class="{ 'crow--sel': selected.has(e.vpath), 'crow--missing': e.missing }"
          :data-testid="'combo-entry'"
          :data-vpath="e.vpath"
        >
          <label class="crow__check" @click.stop>
            <input type="checkbox" :checked="selected.has(e.vpath)" @change="toggleSelect(e.vpath)">
          </label>
          <span class="crow__ic" :data-kind="e.isDir ? 'dir' : fileKind(e.name)">
            <LnIcon :name="e.isDir ? 'folder' : fileIcon(e.name, false)" :size="17" />
          </span>
          <button class="crow__main" type="button" :title="e.vpath" @click="open(e)">
            <span class="crow__nm">{{ e.name }}</span>
            <span class="crow__meta">
              <template v-if="e.missing">已失效</template>
              <template v-else>{{ e.isDir ? '文件夹' : fmtSize(e.size) }} · {{ libName(e.lib) }}<template v-if="!e.isDir"> · {{ fmtTime(e.modTime) }}</template></template>
            </span>
          </button>
          <button
            class="crow__rm"
            type="button"
            :title="`从${kindLabel}移除「${e.name}」`"
            data-testid="combo-entry-remove"
            @click.stop="removeOne(e)"
          >移除</button>
        </div>
      </div>
    </template>

    <LnModal v-model="renameOpen" :title="`重命名${kindLabel}`" width="380px">
      <LnField :label="`${kindLabel}名称`">
        <LnInput v-model="renameValue" data-testid="combo-rename-input" :maxlength="100" @keyup.enter="submitRename" />
      </LnField>
      <template #footer>
        <LnBtn variant="ghost" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!renameValue.trim() || renameBusy" data-testid="combo-rename-ok" @click="submitRename">保存</LnBtn>
      </template>
    </LnModal>

    <ComboAddModal
      v-model="addOpen"
      :existing="existingPaths"
      @add="addEntries"
    />
  </div>
</template>

<style scoped>
.combo {
  display: flex;
  flex-direction: column;
  gap: var(--sp-3);
  min-height: 0;
}
/* embedded:工具栏已上移到页头,内容区只留内容。 */
.combo--embedded { gap: 0; }
.combo__toolbar {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  min-width: 0;
}
.combo__toolbar--embedded {
  flex-direction: row;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--sp-2);
}
.combo__toolbar--embedded .combo__lead { flex: 0 1 auto; }
.combo__toolbar--embedded .combo__ops { flex: 1 1 auto; justify-content: flex-end; }
.combo__toolbar--embedded .combo__title { font-size: var(--fs-md); }
.combo__toolbar--embedded .combo__sub { margin-top: 1px; font-size: var(--fs-caption); }
.combo__toolbar--embedded .combo__dirhead { flex: 1 1 320px; padding: 0; }
.combo__lead { display: flex; align-items: center; gap: var(--sp-2); min-width: 0; }
.combo__back {
  width: 30px;
  height: 30px;
  flex: none;
  display: inline-grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.combo__back:hover { color: var(--l-text); background: var(--l-surface-high); }
.combo__txt { min-width: 0; }
.combo__title { font-size: var(--fs-2xl); font-weight: 700; letter-spacing: -0.01em; line-height: 1.2; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.combo__sub { margin-top: 3px; font-size: var(--fs-sm); color: var(--l-text-dim); }
.combo__ops { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; min-width: 0; }
.combo__filter { width: 176px; }
.combo__seg { display: flex; background: var(--l-surface-high); border-radius: var(--radius-pill); padding: 2px; }
.combo__seg button {
  padding: 4px 12px;
  border-radius: var(--radius-pill);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  transition: color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.combo__seg button.on { color: var(--l-on-primary); background: var(--l-primary); }
/* 统一工具条语言:与 FileToolbar 共用 32px 高 / radius-md / outline / surface token,
   扁平无渐变无阴影;危险操作降为文字,不再用亮红描边抢视觉。 */
.combo__tbtn {
  display: inline-flex;
  flex: none;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 32px;
  padding: 0 var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  color: var(--l-text);
  font-size: var(--fs-caption);
  white-space: nowrap;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease),
    background-color var(--dur-fast) var(--ease);
}
.combo__tbtn:hover { border-color: var(--l-primary); color: var(--l-primary); }
.combo__tbtn--text { border-color: transparent; background: transparent; color: var(--l-text-dim); }
.combo__tbtn--text:hover { background: var(--l-surface-high); color: var(--l-text); }
.combo__tbtn--primary { background: var(--l-primary); border-color: var(--l-primary); color: var(--l-on-primary); }
.combo__tbtn--primary:hover {
  color: var(--l-on-primary);
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 86%, var(--l-on-primary));
}
/* 批量移除是危险操作但高频:只做文字着色 + 普通描边,不用亮红描边抢视觉。 */
.combo__tbtn--danger { color: var(--l-danger); }
.combo__tbtn--danger:hover { color: var(--l-danger); border-color: var(--l-outline); background: var(--l-surface-high); background: color-mix(in srgb, var(--l-danger) 8%, var(--l-surface)); }
.combo__tbtn--danger-text { color: var(--l-danger); }
.combo__tbtn--danger-text:hover { color: var(--l-danger); }
.combo__all { cursor: pointer; }
.combo__all input { accent-color: var(--l-primary); width: 15px; height: 15px; margin: 0; }
.combo__sel { color: var(--l-primary); font-weight: 600; }
.combo__hint { color: var(--l-text-dim); }
/* 输入框与按钮同高,避免一条工具条里出现 44px 与 32px 两种控件。 */
.combo__toolbar--embedded .combo__filter :deep(.ln-input__el) { min-height: 32px; }
.combo__toolbar--embedded .combo__seg button { height: 26px; }
.combo__loading { margin: var(--sp-6) auto; }
.combo__error { color: var(--l-red); font-size: var(--fs-sm); padding: var(--sp-3); }
.combo__body {
  display: flex;
  flex-direction: column;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  overflow: hidden;
}
.combo__body--grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: var(--sp-3);
  padding: 0;
  border: 0;
  background: none;
  overflow: visible;
}
.crow {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: 0 var(--sp-3);
  min-height: 44px;
  border-bottom: 1px solid var(--l-outline);
  border-bottom-color: color-mix(in srgb, var(--l-outline) 60%, transparent);
  background: var(--l-surface);
  transition: background-color var(--dur-fast) var(--ease);
}
.crow:last-child { border-bottom: 0; }
.crow:hover { background: var(--l-surface-high); }
.crow--sel {
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-primary) 8%, var(--l-surface));
}
.crow--missing .crow__nm { color: var(--l-text-dim); text-decoration: line-through; }
.combo__body--grid .crow {
  position: relative;
  flex-direction: column;
  align-items: flex-start;
  gap: var(--sp-2);
  min-height: 112px;
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  min-width: 0;
}
.combo__body--grid .crow:hover { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 55%, var(--l-outline)); }
.combo__body--grid .crow:last-child { border-bottom: var(--stroke) solid var(--l-outline); }
.combo__body--grid .crow--sel { border-color: var(--l-primary); outline: 1px solid var(--l-primary); outline-offset: -1px; }
.combo__body--grid .crow__ic { width: 36px; height: 36px; }
.combo__body--grid .crow__main { width: 100%; flex: 1 1 auto; }
.combo__body--grid .crow__check { position: absolute; top: 8px; right: 8px; opacity: 0; }
.combo__body--grid .crow:hover .crow__check,
.combo__body--grid .crow--sel .crow__check { opacity: 1; }
.combo__body--grid .crow__rm { position: absolute; right: 8px; bottom: 8px; }
.crow__check { display: inline-flex; opacity: 0; transition: opacity var(--dur-fast) var(--ease); }
.crow:hover .crow__check,
.crow--sel .crow__check { opacity: 1; }
@media (hover: none) { .crow__check { opacity: 1; } }
.crow__ic {
  flex: none;
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-primary);
}
.crow__ic[data-kind='image'] { color: var(--l-green); }
.crow__ic[data-kind='video'] { color: var(--l-rose); }
.crow__ic[data-kind='audio'] { color: var(--l-amber); }
.crow__main {
  flex: 1 1 auto;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 1px;
  padding: 6px 0;
  text-align: left;
}
.crow__nm { max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-sm); }
.crow__meta { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 100%; }
/* 单条移除改为明确的「移除」文字按钮 + 确认框,不再用 hover 出现的裸 X。 */
.crow__rm {
  flex: none;
  height: 28px;
  padding: 0 10px;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  white-space: nowrap;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.crow:hover .crow__rm,
.crow__rm:focus-visible { opacity: 1; }
.crow__rm:hover {
  color: var(--l-danger);
  background: var(--l-surface-high);
  background: color-mix(in srgb, var(--l-danger) 10%, var(--l-surface));
}
/* embedded 页内目录:返回上级 / 返回合集 + 当前路径,扁平无阴影 */
.combo__dirhead {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
  padding: 2px 2px var(--sp-1);
}
.combo__dirback {
  padding: 4px 10px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface);
  color: var(--l-text);
  font-size: var(--fs-caption);
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.combo__dirback:hover { border-color: var(--l-primary); color: var(--l-primary); }
.combo__dirpath {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-family: var(--font-mono, ui-monospace, monospace);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
@media (max-width: 720px) {
  .combo__filter { width: 100%; }
  .combo__ops { width: 100%; }
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .combo__title { font-size: var(--fs-xl); }
}
</style>
