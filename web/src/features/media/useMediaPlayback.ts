// 媒体库的播放态生命周期:进入播放界面前的滚动位置记忆(.shell__main 与 window
// 双容器)、浏览器历史记录压栈(后退先退播放界面)、完整退出 closePlayers
// (关三类界面 + 清状态 + 可选清列表)与 startTypePlayer(按类型分流打开)。
import { nextTick } from 'vue'
import type { ComputedRef, Ref } from 'vue'
import type { MediaType } from '@/api/modules/media'

type PlayerApi = ReturnType<typeof import('./useMediaPlayer')['useMediaPlayer']>
type ImageApi = ReturnType<typeof import('./useMediaImageViewer')['useMediaImageViewer']>

export function useMediaPlayback(deps: {
  player: PlayerApi
  image: ImageApi
  /** 三类播放/查看态是否任一打开(播放态与浏览态互斥的判定基准)。 */
  playingNow: ComputedRef<boolean>
  /** 列表筛选 chip(关闭播放态时清空)。 */
  listChip: Ref<string>
  playerFilter: Ref<string>
  playStart: Ref<string>
  /** 音乐内联播放态(音频分支;定义在父组件)。 */
  playInline: Ref<boolean>
  /** 音乐内联打开(音频分支;定义在父组件)。 */
  openMusicInline: (path: string) => void
  /** 文档阅读态(文档分支;定义在父组件)。 */
  docOpen?: Ref<boolean>
  /** 打开文档阅读器(文档分支;定义在父组件)。 */
  openDoc?: (row?: { path: string }) => void
}) {
  function backToLibrary(): void {
    closePlayers(false)
  }

  /** 真正的页面滚动容器是布局里的 .shell__main(不是 window),两者都要照顾。 */
  function scrollHost(): HTMLElement | null {
    return document.querySelector<HTMLElement>('.shell__main')
  }
  /** 进入播放界面前的滚动位置;关闭后还原,避免从列表中部点开、返回时弹回顶部。 */
  let playerEntryScrollTop = 0
  function rememberPlayerScroll(): void {
    playerEntryScrollTop = scrollHost()?.scrollTop ?? window.scrollY
  }
  function restorePlayerScroll(): void {
    // 浏览区重新挂载后高度才恢复;连补两帧,等列表行落定再还原。
    void nextTick(() => requestAnimationFrame(() => {
      const host = scrollHost()
      if (host) host.scrollTop = playerEntryScrollTop
      window.scrollTo(0, playerEntryScrollTop)
      requestAnimationFrame(() => {
        const again = scrollHost()
        if (again) again.scrollTop = playerEntryScrollTop
      })
    }))
  }
  /** 打开播放界面时把容器与文档一起归位,避免从列表中段点开时舞台停在半空。 */
  function resetPlayerScroll(): void {
    const host = scrollHost()
    if (host) host.scrollTop = 0
    window.scrollTo({ top: 0 })
  }

  /**
   * 播放态压一条同 URL 的历史记录:浏览器「后退」先退出播放界面,而不是直接离开媒体库。
   * 主动关闭时把这条记录消费掉,避免下次后退多退一页。
   */
  let playerHistoryPushed = false
  function pushPlayerHistory(): void {
    if (playerHistoryPushed) return
    try {
      history.pushState({ ...(history.state || {}), mediaPlayer: true }, '')
      playerHistoryPushed = true
    } catch {
      /* 隐私模式 / 沙箱限制:退化为只能点按钮退出 */
    }
  }
  function onPlayerPopState(): void {
    if (!playerHistoryPushed) return
    playerHistoryPushed = false
    if (deps.playingNow.value) closePlayers(false)
  }

  /* ---------- 播放态隔离:三种类型各自持有列表与索引 ---------- */
  /**
   * 完整退出所有播放/查看态。clearLists=true 时同时清空列表与索引,
   * 用于「切换类型」和深链切换;普通返回只关界面,保留当前类型的列表。
   */
  function closePlayers(clearLists: boolean, keepHistory = false): void {
    const wasOpen = deps.player.vidOpen.value || deps.image.imgOpen.value || deps.playInline.value || !!deps.docOpen?.value
    deps.image.stopImgSlide()
    // 关闭前强制保存视频进度:此时 vpath() 仍指向当前片源,清零 vidCur 之后就读不到了。
    if (deps.player.vidOpen.value) deps.player.videoExtras.dispose(deps.player.vidCur.value, deps.player.vidDur.value)
    // 三类界面必须一起关:音乐内联态(playInline)同样替换浏览区,
    // 漏掉它会导致切类型/返回媒体库时音乐界面残留在新界面下方(界面叠加)。
    deps.player.vidOpen.value = false
    deps.image.imgOpen.value = false
    deps.playInline.value = false
    if (deps.docOpen) deps.docOpen.value = false
    deps.player.vidMenu.value = null
    deps.player.vidCur.value = 0
    deps.player.vidDur.value = 0
    deps.player.vidSeek.value = 0
    deps.player.vidPlaying.value = false
    deps.player.vidLoading.value = false
    deps.player.vidError.value = ''
    deps.player.cancelVidNextHint()
    deps.image.imgReset()
    deps.image.imgInfo.value = null
    deps.image.imgInfoBusy.value = false
    deps.image.imgFailed.value = new Set()
    deps.listChip.value = ''
    deps.playerFilter.value = ''
    if (clearLists) {
      deps.player.vidList.value = []
      deps.player.vidIndex.value = 0
      deps.image.imgList.value = []
      deps.image.imgIndex.value = 0
      deps.playStart.value = ''
    }
    if (wasOpen) {
      restorePlayerScroll()
      // 切换类型时保留当前历史记录,由新播放器复用同一条目。
      // 若先 history.back() 再立刻 pushState,back 的 popstate 会异步到达,
      // 把刚打开的新播放器当成「用户按了返回」关掉(音乐切视频播放器闪现即消失)。
      if (!keepHistory && playerHistoryPushed) {
        playerHistoryPushed = false
        history.back()
      }
    }
  }

  /** 切类型后目标列表为空时释放保留的历史条目,避免下一次后退被空播放器吞掉。 */
  function releasePlayerHistory(): void {
    if (!playerHistoryPushed) return
    playerHistoryPushed = false
    history.back()
  }

  /** 用指定类型自己的列表进入对应播放界面(不读其他类型的状态)。 */
  function startTypePlayer(t: MediaType, list: { path: string; name: string; size: number; modTime: number }[]): void {
    if (!list.length) return
    if (t === 'audio') {
      deps.openMusicInline(list[0]?.path ?? '')
    } else if (t === 'image') {
      deps.image.openImage(list, 0)
    } else if (t === 'doc') {
      deps.openDoc?.(list[0])
    } else {
      deps.player.openVideo(list, 0)
    }
  }

  return {
    backToLibrary, scrollHost, rememberPlayerScroll, restorePlayerScroll, resetPlayerScroll,
    pushPlayerHistory, onPlayerPopState, closePlayers, releasePlayerHistory, startTypePlayer,
  }
}
