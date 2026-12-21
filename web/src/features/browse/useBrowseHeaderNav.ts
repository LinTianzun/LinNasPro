// 顶栏导航与刷新:面包屑根入口回总览 + 刷新按钮按当前视图重载数据源。
import type { Ref } from 'vue'
import type { useRouter } from 'vue-router'
import type { useBrowseStore } from '@/stores/browse'

export function useBrowseHeaderNav(deps: {
  store: ReturnType<typeof useBrowseStore>
  router: ReturnType<typeof useRouter>
  typeKind: Ref<string>
  clearLib: () => void
  goToVPath: (libId: string, vp: string, libName: string) => void | Promise<void>
  loadRailLibs: () => Promise<void> | void
  loadType: (kind: string) => Promise<void> | void
}) {
  /** 面包屑「全部存储库」根入口(空 vpath)回到库总览;其余走正常目录跳转。 */
  function onCrumbNav(vp: string) {
    if (!vp) {
      deps.clearLib()
      void deps.router.replace({ query: {} })
      return
    }
    if (deps.store.libId) void deps.goToVPath(deps.store.libId, vp, deps.store.libName)
  }

  /** 顶栏刷新按钮:按当前视图刷新对应数据源。 */
  function refreshCurrent() {
    if (deps.typeKind.value) {
      void deps.loadType(deps.typeKind.value)
      return
    }
    if (deps.store.libId) {
      deps.store.clearSelection()
      void deps.store.refresh({ silent: true })
      void deps.loadRailLibs()
      return
    }
    void deps.loadRailLibs()
  }

  return { onCrumbNav, refreshCurrent }
}