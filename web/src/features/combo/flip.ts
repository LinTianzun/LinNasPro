// 拖拽排序的 FLIP 位移动画:DOM 重排后让其它条目从旧位置滑到新位置,
// 视觉上更接近手机桌面「拖起一个,其它图标让位」的手感。
// 只读布局、不写样式,结束后浏览器自然回到最终位置;
// 用户开启「减少动态效果」时直接跳过。

export type RectMap = Map<string, DOMRect>

/** 记录容器内每个条目当前的屏幕位置(以 data-flip-key 为键)。 */
export function captureFlip(selector: string): RectMap {
  const map: RectMap = new Map()
  document.querySelectorAll<HTMLElement>(selector).forEach((el) => {
    const key = el.dataset.flipKey
    if (key) map.set(key, el.getBoundingClientRect())
  })
  return map
}

/** 与 captureFlip 配对:重排渲染完成后调用,按位移差播放 260ms 的过渡。
 *  时长落在 220–280ms 区间、用 (.2,.8,.2,1) 的缓出曲线,让「其它条目让位」慢一点、顺一点,
 *  不再出现 180ms 那种一眨眼就到位的跳变感。 */
export function playFlip(selector: string, before: RectMap, duration = 260): void {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  document.querySelectorAll<HTMLElement>(selector).forEach((el) => {
    const key = el.dataset.flipKey
    const prev = key ? before.get(key) : undefined
    if (!prev) return
    const now = el.getBoundingClientRect()
    const dx = prev.left - now.left
    const dy = prev.top - now.top
    if (Math.abs(dx) < 1 && Math.abs(dy) < 1) return
    el.animate(
      [{ transform: `translate(${dx}px, ${dy}px)` }, { transform: 'translate(0, 0)' }],
      { duration, easing: 'cubic-bezier(.2,.8,.2,1)' },
    )
  })
}
