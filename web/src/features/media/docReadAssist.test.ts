import { describe, expect, it, vi } from 'vitest'
import {
  AUTO_SCROLL_SPEEDS,
  DocSpeechPlayer,
  READ_ASSIST_DEFAULTS,
  TTS_RATES,
  buildSpeechSegments,
  chunkSpeechText,
  locateSpeechStart,
  nextAutoScrollTop,
  normalizeReadAssistPrefs,
  type DocSpeakSegment,
  type SpeechEngine,
  type SpeechEngineOptions,
} from './docReadAssist'
import type { DocChapterLike, DocPage } from './docPaging'

function page(n: number, paras: string[], chapterIndex = 0, chapter = `第 ${n} 页`): DocPage {
  return { page: n, title: '测试书', chapter, chapterIndex, paras, text: paras.join('\n\n') }
}

describe('buildSpeechSegments', () => {
  it('滚动 / 分页模式按页段落生成 s-页-序 键并跳过空段', () => {
    const pages = [page(1, ['第一段。', '   ', '第二段。']), page(2, ['第三段。'], 1, '第二章')]
    const segs = buildSpeechSegments({ mode: 'scroll', pages, chapters: [], chapterParas: [] })
    expect(segs.map((s) => s.key)).toEqual(['s-1-0', 's-1-2', 's-2-0'])
    expect(segs.map((s) => s.page)).toEqual([1, 1, 2])
    expect(segs[2]).toMatchObject({ chapterIndex: 1, chapterTitle: '第二章', paraIndex: 0, kind: 'para' })
    expect(buildSpeechSegments({ mode: 'paged', pages, chapters: [], chapterParas: [] })).toEqual(segs)
  })

  it('小说模式先读章节标题再逐段朗读,标题为空的章不生成标题段', () => {
    const chapters: DocChapterLike[] = [
      { title: '第一卷 家有妖狐' },
      { title: '第一章 家有狐妖', text: '正文一。\n正文二。' },
      { title: '', text: '无题正文。' },
    ]
    const chapterParas = [[], ['正文一。', '正文二。'], ['无题正文。']]
    const segs = buildSpeechSegments({ mode: 'novel', pages: [], chapters, chapterParas })
    expect(segs.map((s) => s.key)).toEqual(['n-0-t', 'n-1-t', 'n-1-0', 'n-1-1', 'n-2-0'])
    expect(segs[0]).toMatchObject({ kind: 'title', chapterTitle: '第一卷 家有妖狐' })
    expect(segs[2]).toMatchObject({ kind: 'para', chapterIndex: 1, paraIndex: 0 })
  })

  it('正文为空时返回空队列', () => {
    expect(buildSpeechSegments({ mode: 'novel', pages: [page(1, [])], chapters: [{ title: '', text: '' }], chapterParas: [[]] })).toEqual([])
  })
})

describe('locateSpeechStart', () => {
  const segs: DocSpeakSegment[] = [
    { key: 's-1-0', text: 'a', page: 1, chapterIndex: 0, chapterTitle: '', paraIndex: 0, kind: 'para' },
    { key: 's-3-0', text: 'b', page: 3, chapterIndex: 2, chapterTitle: '', paraIndex: 0, kind: 'para' },
  ]
  it('从当前页 / 当前章对应的第一条开始', () => {
    expect(locateSpeechStart(segs, 'scroll', 2, 1)).toBe(1)
    expect(locateSpeechStart(segs, 'novel', 1, 1)).toBe(1)
    expect(locateSpeechStart(segs, 'scroll', 9, 9)).toBe(0)
    expect(locateSpeechStart([], 'scroll', 1, 0)).toBe(0)
  })
})

describe('chunkSpeechText', () => {
  it('短句原样返回,空白归一', () => {
    expect(chunkSpeechText('  你好   世界。 ')).toEqual(['你好 世界。'])
    expect(chunkSpeechText('   ')).toEqual([])
  })
  it('长文本按标点切分且不丢字、不超上限', () => {
    const sentence = '这是一个用来测试朗读分段的句子，长度刚好超过上限一点点。'
    const text = sentence.repeat(6)
    const chunks = chunkSpeechText(text, 40)
    expect(chunks.length).toBeGreaterThan(1)
    for (const c of chunks) expect(c.length).toBeLessThanOrEqual(40)
    expect(chunks.join('')).toBe(text)
  })
  it('无标点长串硬切', () => {
    const chunks = chunkSpeechText('a'.repeat(95), 40)
    expect(chunks.map((c) => c.length)).toEqual([40, 40, 15])
    expect(chunks.join('')).toBe('a'.repeat(95))
  })
})

describe('nextAutoScrollTop', () => {
  it('按速度与时间推进并夹在边界内', () => {
    expect(nextAutoScrollTop(100, 1000, 50, 100)).toBe(105)
    expect(nextAutoScrollTop(999, 1000, 50, 100)).toBe(1000)
    expect(nextAutoScrollTop(-5, 1000, 50, 100)).toBe(5)
    expect(nextAutoScrollTop(10, 1000, 50, 10000)).toBe(22.5) // 单帧最多补 250ms,避免切后台回来瞬移
    expect(nextAutoScrollTop(10, 1000, 0, 100)).toBe(10)
    expect(nextAutoScrollTop(10, 1000, 50, 0)).toBe(10)
    expect(nextAutoScrollTop(10, -3, 50, 100)).toBe(0)
  })
})

class FakeEngine implements SpeechEngine {
  spoken: { text: string; opts: SpeechEngineOptions; end: () => void; error: (r: string) => void }[] = []
  cancels = 0
  pauses = 0
  resumes = 0
  speak(text: string, opts: SpeechEngineOptions, onEnd: () => void, onError: (r: string) => void) {
    this.spoken.push({ text, opts, end: onEnd, error: onError })
  }
  cancel() { this.cancels++ }
  pause() { this.pauses++ }
  resume() { this.resumes++ }
  finish() { this.spoken[this.spoken.length - 1]?.end() }
  fail(reason: string) { this.spoken[this.spoken.length - 1]?.error(reason) }
}

function makeSegments(texts: string[]): DocSpeakSegment[] {
  return texts.map((text, i) => ({
    key: `k-${i}`, text, page: 1, chapterIndex: 0, chapterTitle: '第一章', paraIndex: i, kind: 'para',
  }))
}

describe('DocSpeechPlayer', () => {
  it('顺序朗读分段与分句,并在结束后通知', () => {
    const engine = new FakeEngine()
    const onSegment = vi.fn()
    const onFinish = vi.fn()
    const onPlaying = vi.fn()
    const player = new DocSpeechPlayer(engine, makeSegments(['第一段。', '第二段。']), { rate: 1 }, { onSegment, onFinish, onPlaying })
    player.start(0)
    expect(player.isPlaying).toBe(true)
    expect(onSegment).toHaveBeenLastCalledWith(0, expect.objectContaining({ key: 'k-0' }))
    expect(engine.spoken[0].text).toBe('第一段。')
    engine.finish()
    expect(onSegment).toHaveBeenLastCalledWith(1, expect.objectContaining({ key: 'k-1' }))
    expect(engine.spoken[1].text).toBe('第二段。')
    engine.finish()
    expect(player.isActive).toBe(false)
    expect(onFinish).toHaveBeenCalledTimes(1)
    expect(onPlaying).toHaveBeenLastCalledWith(false)
  })

  it('长段切成多句依次播报', () => {
    const engine = new FakeEngine()
    const long = '这是一个很长的段落。'.repeat(25)
    const player = new DocSpeechPlayer(engine, makeSegments([long]), { rate: 1 })
    player.start()
    const first = engine.spoken[0]
    expect(first.text.length).toBeLessThanOrEqual(180)
    engine.finish()
    expect(engine.spoken.length).toBe(2)
    expect(engine.spoken[1].text.length).toBeGreaterThan(0)
  })

  it('暂停 / 继续 / 停止走引擎且状态正确', () => {
    const engine = new FakeEngine()
    const onPlaying = vi.fn()
    const player = new DocSpeechPlayer(engine, makeSegments(['甲。', '乙。']), { rate: 1 }, { onPlaying })
    player.pause() // 未开始时不做事
    expect(engine.pauses).toBe(0)
    player.start(1)
    player.pause()
    expect(player.isPaused).toBe(true)
    expect(engine.pauses).toBe(1)
    player.resume()
    expect(player.isPlaying).toBe(true)
    expect(engine.resumes).toBe(1)
    player.stop()
    expect(engine.cancels).toBe(1)
    expect(player.isActive).toBe(false)
    // 停止后迟到的回调不再推进
    engine.finish()
    expect(engine.spoken.length).toBe(1)
  })

  it('变速 / 变声重播当前段;取消类错误静默跳过,其余错误上报并继续', () => {
    const engine = new FakeEngine()
    const onError = vi.fn()
    const onSegment = vi.fn()
    const player = new DocSpeechPlayer(engine, makeSegments(['甲。', '乙。']), { rate: 1 }, { onError, onSegment })
    player.start(0)
    player.setRate(1.5)
    expect(engine.cancels).toBe(1)
    expect(engine.spoken.length).toBe(2)
    expect(engine.spoken[engine.spoken.length - 1].opts.rate).toBe(1.5)
    expect(onSegment).toHaveBeenCalledTimes(1)
    // 变速前旧朗读的迟到回调不再推进队列
    engine.spoken[0].end()
    expect(engine.spoken.length).toBe(2)
    engine.fail('canceled')
    expect(onError).not.toHaveBeenCalled()
    expect(engine.spoken.length).toBe(2)
    engine.fail('network')
    expect(onError).toHaveBeenCalledWith('network')
    expect(player.currentIndex).toBe(1)
    expect(engine.spoken.length).toBe(3)
    engine.fail('interrupted')
    expect(onError).toHaveBeenCalledTimes(1)
    expect(engine.spoken[engine.spoken.length - 1].text).toBe('乙。')
  })

  it('空队列 start 不报错;越界起点夹到末尾', () => {
    const engine = new FakeEngine()
    const empty = new DocSpeechPlayer(engine, [], { rate: 1 })
    empty.start()
    expect(empty.isActive).toBe(false)
    const player = new DocSpeechPlayer(engine, makeSegments(['甲。', '乙。']), { rate: 1 })
    player.start(99)
    expect(player.currentIndex).toBe(1)
    expect(engine.spoken[0].text).toBe('乙。')
  })

  it('jumpTo 可直接跳到上一段 / 下一段并从头播放,暂停态也会恢复播放', () => {
    const engine = new FakeEngine()
    const onSegment = vi.fn()
    const onPlaying = vi.fn()
    const player = new DocSpeechPlayer(engine, makeSegments(['甲。', '乙。', '丙。']), { rate: 1 }, { onSegment, onPlaying })
    player.jumpTo(2)
    expect(player.isPlaying).toBe(true)
    expect(player.currentIndex).toBe(2)
    expect(engine.spoken[engine.spoken.length - 1].text).toBe('丙。')
    expect(onSegment).toHaveBeenLastCalledWith(2, expect.objectContaining({ key: 'k-2' }))
    player.pause()
    player.jumpTo(0)
    expect(player.isPlaying).toBe(true)
    expect(player.currentIndex).toBe(0)
    expect(engine.spoken[engine.spoken.length - 1].text).toBe('甲。')
    expect(onPlaying).toHaveBeenLastCalledWith(true)
    // 迟到回调来自被取消的旧段,不应推进当前段
    engine.spoken[engine.spoken.length - 2].end()
    expect(player.currentIndex).toBe(0)
    player.jumpTo(99)
    expect(player.currentIndex).toBe(2)
  })
})

describe('normalizeReadAssistPrefs', () => {
  it('非法值回落默认,合法值保留', () => {
    expect(normalizeReadAssistPrefs(undefined)).toEqual(READ_ASSIST_DEFAULTS)
    expect(normalizeReadAssistPrefs({ ttsRate: 99, autoScrollSpeed: -1, ttsVoice: 5 })).toEqual(READ_ASSIST_DEFAULTS)
    expect(normalizeReadAssistPrefs({ ttsRate: TTS_RATES[3], autoScrollSpeed: AUTO_SCROLL_SPEEDS[0], ttsVoice: 'x' }))
      .toEqual({ ttsRate: TTS_RATES[3], autoScrollSpeed: AUTO_SCROLL_SPEEDS[0], ttsVoice: 'x' })
  })
})