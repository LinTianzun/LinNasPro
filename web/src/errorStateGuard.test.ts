// N-19 错误态棘轮(源码文本扫描,不挂组件):
// 13 个目标页面必须接入 LnErrorState(整块错误态,带重试),已有数据时的刷新失败走内联错误条;
// 不许退回「只 toast、一闪而过」或页面级裸 __error 红字块。清单见 docs/TODO_2026-12-11.md §N-19 / §A10。
import { describe, expect, it } from 'vitest'
import fs from 'node:fs'
import path from 'node:path'

/** 相对 src/features 的 13 个目标页面 */
const PAGES = [
  'media/MediaView.vue',
  'music/MusicView.vue',
  'search/SearchView.vue',
  'vault/VaultView.vue',
  'remote/RemoteView.vue',
  'profile/ProfileView.vue',
  'pair/PairView.vue',
  'combo/ComboView.vue',
  'tasks/TasksView.vue',
  'audit/AuditView.vue',
  'space/SpaceView.vue',
  'devices/DevicesView.vue',
  'inbox/InboxView.vue',
]

const pagePath = (rel: string) => path.join(process.cwd(), 'src/features', rel)
const readPage = (rel: string) => fs.readFileSync(pagePath(rel), 'utf8')

describe('errorStateGuard(N-19 错误态棘轮)', () => {
  it.each(PAGES)('%s 必须接入 LnErrorState 且带重试入口', rel => {
    const src = readPage(rel)
    expect(src, `${rel} 必须 import LnErrorState(页面级失败不能只 toast)`).toContain('import LnErrorState')
    expect(src, `${rel} 的错误态必须可重试(@retry)`).toContain('@retry')
    expect(src, `${rel} 的错误态必须带 data-testid 供 e2e 定位`).toMatch(/data-testid="[a-z-]*error/)
  })

  it('13 个页面清单必须与磁盘一致(文件被移动 / 重命名时要同步更新本清单)', () => {
    for (const rel of PAGES) {
      expect(fs.existsSync(pagePath(rel)), `${rel} 不存在,请同步更新 PAGES 清单`).toBe(true)
    }
  })

  it('页面级整块错误不得退回裸 __error 红字块(v-if + __error 组合)', () => {
    // 只挡「v-if="error" class="xxx__error"」这种一页级裸错误块;表单内的小错误
    // (vl__err / pw__err / setup__err 等带在弹窗里)与 v-else-if 的内联提示不算。
    for (const rel of PAGES) {
      const src = readPage(rel)
      expect(src, `${rel} 出现裸页面级错误块,请改用 LnErrorState`).not.toMatch(
        /<div\s+v-if="[^"]*(?:error|Error)[^"]*"\s+class="[a-z]+__error"/,
      )
    }
  })

  it('StorageView 页签加载失败保留持久内联错误条(不在 13 页清单内,单独锁住)', () => {
    const src = fs.readFileSync(path.join(process.cwd(), 'src/features/storage/StorageView.vue'), 'utf8')
    expect(src).toContain('data-testid="storage-tab-error"')
    expect(src).toContain('data-testid="storage-tab-error-retry"')
  })
})
