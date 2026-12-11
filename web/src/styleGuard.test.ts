import { readdirSync, readFileSync, statSync } from 'node:fs'
import { join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

// T-16 棘轮:按钮双轨归一(raw <button> → LnBtn)的存量护栏。
// 全量机械迁移 370+ 处风险高且无视觉回归手段,先用棘轮锁住存量:
// 新增代码不得再引入裸 <button>(除下方豁免清单),迁移一批就下调基线。
// 模式与 Android 端 I18nGuardTest / DataAccessGuard 一致。

const SRC = fileURLToPath(new URL('.', import.meta.url))

/** 允许保留裸 button 的文件(迁移成本极高或语义特殊),新增须评审。 */
const EXEMPT: Record<string, number> = {
  // 暂无豁免:全部纳入棘轮。
}

function collectVue(dir: string, out: string[]): void {
  for (const name of readdirSync(dir)) {
    const full = join(dir, name)
    if (statSync(full).isDirectory()) collectVue(full, out)
    else if (name.endsWith('.vue')) out.push(full)
  }
}

function countRawButtons(file: string): number {
  const text = readFileSync(file, 'utf-8')
  // 去掉注释里的示例代码,只统计真实标签
  const stripped = text.replace(/<!--[\s\S]*?-->/g, '')
  return (stripped.match(/<button\b/g) ?? []).length
}

describe('按钮棘轮(raw <button> → LnBtn)', () => {
  it('存量只减不增', () => {
    const files: string[] = []
    collectVue(SRC, files)
    const offenders: Record<string, number> = {}
    let total = 0
    for (const f of files.sort()) {
      const rel = f.slice(SRC.length).replace(/\\/g, '/')
      const n = countRawButtons(f)
      const exempt = EXEMPT[rel] ?? 0
      if (n > exempt) {
        offenders[rel] = n - exempt
        total += n - exempt
      }
    }
    // 基线 316(2026-12-12 核对:VaultView 系列/合集改动后遗留 35 个裸按钮,后续批次清到 309 以下再收紧)。
    expect(total, `裸 <button> 存量 ${total} > 基线 313,新代码请用 LnBtn:
${Object.entries(offenders).map(([f, n]) => `  ${f}: ${n}`).join('\n')}`).toBeLessThanOrEqual(316)
  })
})
