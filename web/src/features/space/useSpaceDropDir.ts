// 对话空间「附件落盘目录」选择器:账号级落盘根下浏览 / 新建子目录 / 选择并保存。
// 从 SpaceView.vue 拆出(纯重构),只负责目录选择与持久化,不参与消息收发。
import { computed, ref, type Ref } from 'vue'
import {
  getSpaceDropDir,
  listSpaceDropDirs,
  mkdirSpaceDropDir,
  setSpaceDropDir,
  type SpaceDropDirEntry,
} from '@/api/modules/space'
import { toast } from '@/stores/toast'
import { convKey, loadConvDropDirs, saveConvDropDir } from './spaceLocalState'

export interface SpaceDropDirDeps {
  activeConvId: Ref<string>
  errText: (e: unknown, fallback?: string) => string
}

export function useSpaceDropDir(deps: SpaceDropDirDeps) {
  const { activeConvId, errText } = deps

  /** 账号级落盘目录(服务端真实配置);读取失败时回落到展示默认值。 */
  const dropDir = ref('Chat/my_device')
  const dropPath = computed(() => `/Storage/${dropDir.value}/`)
  /** 输入区上方 pill 文案（对齐设计稿：附件落盘: 默认存储库 / Chat/my_device）。 */
  const dropPillText = computed(() => `默认存储库 / ${dropDir.value}`)
  const dropEditOpen = ref(false)
  const dropSaving = ref(false)
  // 目录选择器状态：在落盘根下浏览子目录并选择，不再手输路径。
  const dropBrowsePath = ref('')
  const dropBrowseParent = ref('')
  const dropBrowseRoot = ref(true)
  const dropBrowseBase = ref('space/drop')
  const dropBrowseDirs = ref<SpaceDropDirEntry[]>([])
  const dropBrowseLoading = ref(false)
  const dropBrowseErr = ref('')
  const dropSelected = ref('')
  const dropNewName = ref('')
  const dropCreating = ref(false)
  /** 面包屑：把当前浏览路径按 / 拆开，逐段可点。 */
  const dropCrumbs = computed(() => {
    const segs = dropBrowsePath.value ? dropBrowsePath.value.split('/') : []
    return segs.map((name, i) => ({ name, path: segs.slice(0, i + 1).join('/') }))
  })

  const convDropDirs = ref<Record<string, string>>(loadConvDropDirs())

  async function loadDropDir(): Promise<void> {
    try {
      const r = await getSpaceDropDir()
      dropDir.value = convDropDirs.value[convKey(activeConvId.value)] || r.dir || r.default || 'Chat/my_device'
    } catch {
      // 旧服务端没有该接口时保留默认值,不影响其它功能。
    }
  }

  async function loadDropDirs(path = ''): Promise<void> {
    dropBrowseLoading.value = true
    dropBrowseErr.value = ''
    try {
      const r = await listSpaceDropDirs(path)
      dropBrowsePath.value = r.path || ''
      dropBrowseParent.value = r.parent || ''
      dropBrowseRoot.value = !!r.root
      dropBrowseBase.value = r.base || 'space/drop'
      dropBrowseDirs.value = r.dirs ?? []
      if (!r.path && !dropSelected.value) dropSelected.value = r.current || dropDir.value
    } catch (e) {
      dropBrowseErr.value = errText(e, '读取目录失败')
      dropBrowseDirs.value = []
    } finally {
      dropBrowseLoading.value = false
    }
  }

  function openDropEdit(): void {
    dropSelected.value = dropDir.value
    dropNewName.value = ''
    dropEditOpen.value = true
    void loadDropDirs('')
  }

  function pickDropDir(path: string): void {
    dropSelected.value = path
  }

  function enterDropDir(path: string): void {
    dropSelected.value = path
    void loadDropDirs(path)
  }

  async function createDropSubdir(): Promise<void> {
    const name = dropNewName.value.trim()
    if (!name || dropCreating.value) return
    const dir = dropBrowsePath.value ? `${dropBrowsePath.value}/${name}` : name
    dropCreating.value = true
    try {
      await mkdirSpaceDropDir(dir)
      dropNewName.value = ''
      dropSelected.value = dir
      toast(`已新建目录 ${dir}`, 'ok')
      await loadDropDirs(dropBrowsePath.value)
    } catch (e) {
      toast(errText(e, '新建目录失败'), 'err')
    } finally {
      dropCreating.value = false
    }
  }

  function resetDropDefault(): void {
    dropSelected.value = 'Chat/my_device'
  }

  async function saveDropDir(): Promise<void> {
    if (dropSaving.value) return
    dropSaving.value = true
    try {
      const r = await setSpaceDropDir((dropSelected.value || '').trim())
      saveConvDropDir(activeConvId.value, r.dir)
      convDropDirs.value = loadConvDropDirs()
      dropDir.value = r.dir
      dropEditOpen.value = false
      toast('落盘目录已更新', 'ok')
    } catch (e) {
      toast(errText(e, '保存落盘目录失败'), 'err')
    } finally {
      dropSaving.value = false
    }
  }

  return {
    dropDir,
    dropPath,
    dropPillText,
    dropEditOpen,
    dropSaving,
    dropBrowsePath,
    dropBrowseParent,
    dropBrowseRoot,
    dropBrowseBase,
    dropBrowseDirs,
    dropBrowseLoading,
    dropBrowseErr,
    dropSelected,
    dropNewName,
    dropCreating,
    dropCrumbs,
    convDropDirs,
    loadDropDir,
    loadDropDirs,
    openDropEdit,
    pickDropDir,
    enterDropDir,
    createDropSubdir,
    resetDropDefault,
    saveDropDir,
  }
}