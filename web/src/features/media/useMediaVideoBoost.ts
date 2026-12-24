// 视频播放界面的手感增强:长按画面 2× 临时倍速(松手恢复并吞掉误触 click)、
// J/L 前后 10 秒、< / > 调节倍速,以及视频播放态下的整套键盘快捷键。
// 从 MediaView.vue 抽离,避免主文件行数回涨触发 split guard。
import { ref } from 'vue'
import type { Ref } from 'vue'

export function useMediaVideoBoost(deps: {
  vidEl: Ref<HTMLVideoElement | null>
  vidRate: Ref<number>
  vidOpen: Ref<boolean>
  vidError: Ref<string>
  vidList: Ref<unknown[]>
  vidIndex: Ref<number>
  vidVol: Ref<number>
  vidPipOn: Ref<boolean>
  rates: readonly number[]
  vidSetRate: (rate: number) => void
  vidSkip: (sec: number) => void
  vidToggle: () => void
  vidVolume: (e: Event) => void
  vidToggleMute: () => void
  vidPlayNext: () => void
  vidPrev: () => void
  vidFull: () => Promise<void> | void
  vidPip: () => Promise<void> | void
  backToLibrary: () => void
  cycleTrack: () => void
  adjustDelay: (sec: number) => void
}) {
  const boost = ref(false)
  let timer: number | undefined
  let suppressClick = false

  function end(): void {
    if (timer) {
      window.clearTimeout(timer)
      timer = undefined
    }
    if (!boost.value) return
    boost.value = false
    const v = deps.vidEl.value
    if (v) v.playbackRate = deps.vidRate.value
  }

  function start(e: PointerEvent): void {
    if (e.pointerType === 'mouse' && e.button !== 0) return
    const t = e.target as HTMLElement | null
    if (t?.closest('.med__hoverctl, .med__pipbar, .med__stageerror')) return
    if (t?.closest('button') && !t.closest('.med__bigplay')) return
    const v = deps.vidEl.value
    if (!v || v.paused || deps.vidError.value) return
    if (timer) window.clearTimeout(timer)
    suppressClick = false
    timer = window.setTimeout(() => {
      timer = undefined
      const el = deps.vidEl.value
      if (!el || el.paused || deps.vidError.value) return
      suppressClick = true
      boost.value = true
      el.playbackRate = 2
    }, 380)
  }

  /** 捕获阶段拦住长按松手产生的 click,避免触发播放 / 暂停或全屏。 */
  function onClickCapture(e: MouseEvent): void {
    if (!suppressClick) return
    suppressClick = false
    e.preventDefault()
    e.stopPropagation()
  }

  function stepRate(dir: number): void {
    const i = deps.rates.indexOf(deps.vidRate.value)
    const next = deps.rates[Math.min(deps.rates.length - 1, Math.max(0, (i < 0 ? 2 : i) + dir))]
    if (next !== undefined && next !== deps.vidRate.value) deps.vidSetRate(next)
  }

  /** 视频播放态键盘:返回 true 表示已消费该按键(调用方无需再处理)。 */
  function handleKey(e: KeyboardEvent): boolean {
    const v = deps.vidEl.value
    const key = e.key
    if (key === ' ' || key === 'k') {
      e.preventDefault()
      deps.vidToggle()
    } else if (key === 'ArrowLeft') {
      e.preventDefault()
      if (v) v.currentTime = Math.max(0, v.currentTime - 5)
    } else if (key === 'ArrowRight') {
      e.preventDefault()
      if (v) v.currentTime = Math.min(v.duration || 0, v.currentTime + 5)
    } else if (key === 'j' || key === 'J') {
      e.preventDefault()
      deps.vidSkip(-10)
    } else if (key === 'l' || key === 'L') {
      e.preventDefault()
      deps.vidSkip(10)
    } else if (key === '<' || key === ',') {
      e.preventDefault()
      stepRate(-1)
    } else if (key === '>' || key === '.') {
      e.preventDefault()
      stepRate(1)
    } else if (key === 'ArrowUp') {
      e.preventDefault()
      deps.vidVolume({ target: { value: String(Math.min(1, deps.vidVol.value + 0.05)) } } as unknown as Event)
    } else if (key === 'ArrowDown') {
      e.preventDefault()
      deps.vidVolume({ target: { value: String(Math.max(0, deps.vidVol.value - 0.05)) } } as unknown as Event)
    } else if (key === 'm' || key === 'M') {
      deps.vidToggleMute()
    } else if (key === 'n' || key === 'N') {
      e.preventDefault()
      deps.vidPlayNext()
    } else if (key === 'p' || key === 'P') {
      e.preventDefault()
      deps.vidPrev()
    } else if (key === 'Home') {
      e.preventDefault()
      if (deps.vidList.value.length) deps.vidIndex.value = 0
    } else if (key === 'End') {
      e.preventDefault()
      if (deps.vidList.value.length) deps.vidIndex.value = deps.vidList.value.length - 1
    } else if (key === 'b' || key === 'B' || key === 'c' || key === 'C') {
      deps.cycleTrack()
    } else if (key === '[') {
      e.preventDefault()
      deps.adjustDelay(-0.5)
    } else if (key === ']') {
      e.preventDefault()
      deps.adjustDelay(0.5)
    } else if (key === 'f' || key === 'F') {
      void deps.vidFull()
    } else if (key === 'Escape') {
      if (deps.vidPipOn.value) void deps.vidPip()
      else deps.backToLibrary()
    }
    return true
  }

  return {
    boost,
    start,
    end,
    reset: () => {
      end()
      suppressClick = false
    },
    onClickCapture,
    stepRate,
    handleKey,
  }
}