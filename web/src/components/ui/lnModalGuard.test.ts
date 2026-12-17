import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import { join } from 'node:path'

/** N-W-4 防回抄棘轮:LnModal 的 aria 标注与滚动锁栈不得回退。 */
const src = readFileSync(join(process.cwd(), 'src/components/ui/LnModal.vue'), 'utf8')

describe('LnModal 可访问性与滚动锁(N-W-4)', () => {
  it('role=dialog 绑定 aria-labelledby 且标题元素带 id', () => {
    expect(src).toContain(':aria-labelledby="title ? titleId : undefined"')
    expect(src).toContain(':id="titleId"')
  })

  it('body 滚动锁走计数,不再直接赋值 overflow=hidden/空串', () => {
    expect(src).toContain('lnModalLockCount')
    // watch 里不再出现单例式开关
    expect(src).not.toContain("document.body.style.overflow = open ? 'hidden' : ''")
    // 卸载时释放,防止「开着弹层路由跳转」锁死滚动
    expect(src).toMatch(/onBeforeUnmount\(\(\) => \{[\s\S]*?releaseScrollLock\(\)/)
  })

  it('计数归零才恢复 overflow(先关的弹层不清掉后开的锁)', () => {
    expect(src).toContain('if (lnModalLockCount === 1) document.body.style.overflow')
    expect(src).toContain("if (lnModalLockCount === 0) document.body.style.overflow = ''")
  })
})
