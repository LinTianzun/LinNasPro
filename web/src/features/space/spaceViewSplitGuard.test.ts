import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'

/**
 * SpaceView 拆出 useSpaceSearch / useSpaceFiles / useSpaceBatch 的防回抄棘轮(2026-12-17,纯重构)。
 *
 * SpaceView.vue 2027→1774 行,搜索定位、会话内「文件」聚合视图、多选批量动作三块搬到
 * 三个组合式。回抄或拆坏都会触发下面的断言。
 */
describe('SpaceView split guard: useSpaceSearch / useSpaceFiles / useSpaceBatch', () => {
  const src = readFileSync(new URL('./SpaceView.vue', import.meta.url), 'utf8')
  const search = readFileSync(new URL('./useSpaceSearch.ts', import.meta.url), 'utf8')
  const files = readFileSync(new URL('./useSpaceFiles.ts', import.meta.url), 'utf8')
  const batch = readFileSync(new URL('./useSpaceBatch.ts', import.meta.url), 'utf8')

  it('SpaceView.vue 行数上限 1600(2026-12-21 再拆输入区与落盘目录后 1536,只减不增)', () => {
    expect(src.split('\n').length).toBeLessThanOrEqual(1600)
  })

  it('SpaceView 通过组合式取状态(含输入区与落盘目录)', () => {
    expect(src).toContain("from './useSpaceSearch'")
    expect(src).toContain("from './useSpaceFiles'")
    expect(src).toContain("from './useSpaceBatch'")
    expect(src).toContain("from './useSpaceComposer'")
    expect(src).toContain("from './useSpaceDropDir'")
    expect(search).toContain('export function useSpaceSearch')
    expect(files).toContain('export function useSpaceFiles')
    expect(batch).toContain('export function useSpaceBatch')
  })

  it('useSpaceComposer / useSpaceDropDir 不把实现回抄回视图', () => {
    const composer = readFileSync(new URL('./useSpaceComposer.ts', import.meta.url), 'utf8')
    const drop = readFileSync(new URL('./useSpaceDropDir.ts', import.meta.url), 'utf8')
    expect(composer).toContain('export function useSpaceComposer')
    for (const name of ['sendText', 'uploadAndSend', 'retryFailed', 'discardFailed', 'beginReply', 'onDrop', 'onPaste']) {
      expect(composer).toMatch(new RegExp(`\\b${name}\\b`))
      expect(src).not.toMatch(new RegExp(`(async )?function ${name}\\b`))
    }
    expect(drop).toContain('export function useSpaceDropDir')
    for (const name of ['loadDropDir', 'loadDropDirs', 'openDropEdit', 'createDropSubdir', 'saveDropDir']) {
      expect(drop).toMatch(new RegExp(`\\b${name}\\b`))
      expect(src).not.toMatch(new RegExp(`(async )?function ${name}\\b`))
    }
    expect(src).not.toContain('async function uploadAndSend')
  })

  it('useSpaceSearch 的关键符号都在 return 里', () => {
    for (const name of [
      'searchQ',
      'searchHits',
      'searching',
      'searchMode',
      'flashSeq',
      'setMsgRef',
      'jumpToSeq',
      'openSearchHit',
      'resetSearch',
      'dropSearchHits',
    ]) {
      expect(search).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('useSpaceFiles 的关键符号都在 return 里', () => {
    for (const name of [
      'filesOpen',
      'filesLoading',
      'filesGroups',
      'filesTotal',
      'thumbFailed',
      'saveOpen',
      'beginSave',
      'onSaveDir',
      'openFiles',
      'onThumbError',
      'previewFile',
    ]) {
      expect(files).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('useSpaceBatch 的关键符号都在 return 里', () => {
    for (const name of [
      'selectMode',
      'selectedSeqs',
      'batchBusy',
      'forwardOpen',
      'forwardTargetId',
      'forwarding',
      'forwardTargets',
      'batchDeleteOpen',
      'batchDeleting',
      'enterSelect',
      'toggleSelect',
      'exitSelect',
      'copySelected',
      'batchDownloadSelected',
      'openForward',
      'submitForward',
      'openBatchDelete',
      'confirmBatchDelete',
    ]) {
      expect(batch).toMatch(new RegExp(`\\b${name}\\b`))
    }
  })

  it('SpaceView 不得回抄搜索定位 / 文件聚合 / 批量动作实现', () => {
    // 搜索与定位
    expect(src).not.toContain('async function jumpToSeq')
    expect(src).not.toContain('async function runSearch')
    expect(src).not.toContain('async function openSearchHit')
    expect(src).not.toContain('const msgEls = new Map')
    expect(src).not.toContain('let searchToken')
    // 文件聚合视图
    expect(src).not.toContain('async function fetchAllMessagesForFiles')
    expect(src).not.toContain('async function openFiles')
    expect(src).not.toContain('function onThumbError')
    expect(src).not.toContain('function previewFile')
    expect(src).not.toContain('function beginSave')
    expect(src).not.toContain('async function onSaveDir')
    // 批量动作
    expect(src).not.toContain('function enterSelect')
    expect(src).not.toContain('function toggleSelect')
    expect(src).not.toContain('function exitSelect')
    expect(src).not.toContain('function copySelected')
    expect(src).not.toContain('async function batchDownloadSelected')
    expect(src).not.toContain('async function submitForward')
    expect(src).not.toContain('async function confirmBatchDelete')
    expect(src).not.toContain('function saveBlob')
  })
})
