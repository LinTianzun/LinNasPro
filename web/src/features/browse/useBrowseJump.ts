// 文件浏览路径跳转(Ctrl+L):解析 /lib1/目录 形式的输入,交互式跳转并回写 URL。
// 从 BrowseView.vue 拆出(2026-12-21,纯重构)。
import { nextTick, ref } from 'vue'
import { jumpVPath, parseJumpPath } from '@/lib/vpathJump'
import { toast } from '@/stores/toast'

export interface BrowseJumpDeps {
  /** 当前存储库 id(根目录时为 null/空)。 */
  libId: () => string | null | undefined
  /** 当前库内路径,打开弹窗时预填。 */
  path: () => string
  /** 跳转到指定存储库内路径(同库 jump / 跨库 open 并同步查询串)。 */
  goTo: (libId: string, vpath: string) => Promise<void>
  /** 跳转成功后清空光标与详情选中。 */
  onJumped: () => void
}

export function useBrowseJump(deps: BrowseJumpDeps) {
  const { libId, path, goTo, onJumped } = deps

  const pathOpen = ref(false)
  const jumpValue = ref('')
  const jumpInput = ref<HTMLInputElement | null>(null)

  function openJump() {
    jumpValue.value = path() || ''
    pathOpen.value = true
    void nextTick(() => jumpInput.value?.select())
  }

  function closeJump() {
    pathOpen.value = false
  }

  /** 跳到输入的库内路径:同库直接换目录,跨库走 open() 并同步查询串。 */
  async function submitJump() {
    const target = parseJumpPath(jumpValue.value, libId() ?? undefined)
    if (!target) {
      toast('路径不对,例:/lib1/家庭影音', 'err')
      return
    }
    const vpath = jumpVPath(target)
    pathOpen.value = false
    try {
      await goTo(target.libId, vpath)
    } catch (e) {
      toast(e instanceof Error ? e.message : '跳转失败', 'err')
      return
    }
    onJumped()
  }

  return { pathOpen, jumpValue, jumpInput, openJump, closeJump, submitJump }
}