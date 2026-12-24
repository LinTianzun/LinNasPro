// 文档阅读辅助:听书(speechSynthesis)与自动滚动。纯逻辑集中在这里,组件只负责调度与 DOM 高亮。
import { docImageId, type DocChapterLike, type DocPage } from './docPaging'

export type ReadAssistMode = 'scroll' | 'novel' | 'paged'

export interface DocSpeakSegment {
  /** 与 DOM 的 data-tts-key 对应,用于高亮与滚动定位。 */
  key: string
  text: string
  /** 竖屏 / 分页模式:所属页;小说模式:最近一页(可能为 0)。 */
  page: number
  chapterIndex: number
  chapterTitle: string
  paraIndex: number
  kind: 'para' | 'title'
}

export const TTS_RATES = [0.8, 1, 1.2, 1.5] as const
export const AUTO_SCROLL_SPEEDS = [24, 36, 54, 78] as const

export function clampIndex(index: number, length: number): number {
  if (!Number.isFinite(index) || length <= 0) return 0
  return Math.min(length - 1, Math.max(0, Math.trunc(index)))
}

/** 从页面 / 章节段落构建朗读队列;空段落跳过,不复制正文(只存引用行文本)。 */
export function buildSpeechSegments(opts: {
  mode: ReadAssistMode
  pages: DocPage[]
  chapters: DocChapterLike[]
  chapterParas: string[][]
}): DocSpeakSegment[] {
  const out: DocSpeakSegment[] = []
  if (opts.mode === 'novel') {
    opts.chapters.forEach((ch, ci) => {
      const title = (ch.title || '').trim()
      if (title) {
        out.push({
          key: `n-${ci}-t`,
          text: title,
          page: 0,
          chapterIndex: ci,
          chapterTitle: title,
          paraIndex: -1,
          kind: 'title',
        })
      }
      const paras = opts.chapterParas[ci] || []
      paras.forEach((p, pi) => {
        const text = p.trim()
        if (!text || docImageId(text)) return
        out.push({
          key: `n-${ci}-${pi}`,
          text,
          page: 0,
          chapterIndex: ci,
          chapterTitle: title || `第 ${ci + 1} 章`,
          paraIndex: pi,
          kind: 'para',
        })
      })
    })
    return out
  }
  for (const p of opts.pages) {
    p.paras.forEach((raw, i) => {
      const text = raw.trim()
      if (!text || docImageId(text)) return
      out.push({
        key: `s-${p.page}-${i}`,
        text,
        page: p.page,
        chapterIndex: p.chapterIndex,
        chapterTitle: p.chapter,
        paraIndex: i,
        kind: 'para',
      })
    })
  }
  return out
}

/** 起点:当前页 / 当前章对应的第一条正文,找不到时从 0 开始。 */
export function locateSpeechStart(
  segments: DocSpeakSegment[],
  mode: ReadAssistMode,
  page: number,
  chapterIndex: number,
): number {
  if (!segments.length) return 0
  const hit = mode === 'novel'
    ? segments.findIndex((s) => s.chapterIndex >= chapterIndex)
    : segments.findIndex((s) => s.page >= page)
  return hit >= 0 ? hit : 0
}

/** 按句号 / 问号 / 分号切成 <= maxLen 的朗读片段,长句无标点时退化到逗号 / 空格 / 硬切。 */
export function chunkSpeechText(text: string, maxLen = 180): string[] {
  const clean = String(text || '').replace(/\s+/g, ' ').trim()
  if (!clean) return []
  const limit = Math.max(20, maxLen)
  const out: string[] = []
  let rest = clean
  while (rest.length > limit) {
    let cut = -1
    const strong = /[。！？!?；;]/
    const weak = /[，,、：:\s]/
    for (let i = Math.min(limit, rest.length - 1); i >= Math.floor(limit * 0.45); i--) {
      if (strong.test(rest[i])) { cut = i + 1; break }
    }
    if (cut < 0) {
      for (let i = Math.min(limit, rest.length - 1); i >= Math.floor(limit * 0.35); i--) {
        if (weak.test(rest[i])) { cut = i + 1; break }
      }
    }
    if (cut < 0) cut = limit
    const piece = rest.slice(0, cut).trim()
    if (piece) out.push(piece)
    rest = rest.slice(cut).trim()
  }
  if (rest) out.push(rest)
  return out
}

export function nextAutoScrollTop(top: number, max: number, pxPerSec: number, dtMs: number): number {
  const limit = Math.max(0, max)
  const cur = Math.min(limit, Math.max(0, top))
  if (!(pxPerSec > 0) || !(dtMs > 0)) return cur
  const dt = Math.min(dtMs, 250)
  return Math.min(limit, cur + (pxPerSec * dt) / 1000)
}

export interface SpeechEngineOptions {
  rate: number
  voiceURI?: string
}

export interface SpeechEngine {
  speak(text: string, opts: SpeechEngineOptions, onEnd: () => void, onError: (reason: string) => void): void
  cancel(): void
  pause(): void
  resume(): void
}

/** 浏览器 speechSynthesis 适配层:不支持的环境返回 null;cancel 后用代次号拦截迟到回调。 */
export function createBrowserSpeechEngine(): SpeechEngine | null {
  if (typeof window === 'undefined') return null
  const synth = (window as Window & { speechSynthesis?: SpeechSynthesis }).speechSynthesis
  const Utter = (window as unknown as { SpeechSynthesisUtterance?: typeof SpeechSynthesisUtterance }).SpeechSynthesisUtterance
  if (!synth || typeof Utter === 'undefined') return null
  let gen = 0
  let paused = false
  return {
    speak(text, opts, onEnd, onError) {
      const mine = ++gen
      const utter = new Utter(text)
      utter.lang = 'zh-CN'
      utter.rate = opts.rate
      try {
        const voices = synth.getVoices?.() || []
        const voice = (opts.voiceURI && voices.find((v) => v.voiceURI === opts.voiceURI)) || voices.find((v) => /^zh/i.test(v.lang))
        if (voice) { utter.voice = voice; utter.lang = voice.lang || 'zh-CN' }
      } catch { /* 浏览器未实现 getVoices 时走默认语音 */ }
      utter.onend = () => { if (mine === gen) onEnd() }
      utter.onerror = (ev) => { if (mine === gen) onError((ev as SpeechSynthesisErrorEvent).error || 'error') }
      try { synth.cancel() } catch { /* ignore */ }
      // Chrome 在 cancel() 后立刻 speak() 偶发被吞,留一帧间隔并校验代次。
      window.setTimeout(() => {
        if (mine !== gen) return
        try {
          synth.speak(utter)
          if (paused) synth.pause()
        } catch { onError('speak-failed') }
      }, 24)
    },
    cancel() { gen++; paused = false; try { synth.cancel() } catch { /* ignore */ } },
    pause() { paused = true; try { synth.pause() } catch { /* ignore */ } },
    resume() { paused = false; try { synth.resume() } catch { /* ignore */ } },
  }
}

export function listSpeechVoices(): { uri: string; label: string }[] {
  if (typeof window === 'undefined') return []
  const synth = (window as Window & { speechSynthesis?: SpeechSynthesis }).speechSynthesis
  if (!synth?.getVoices) return []
  try {
    return synth.getVoices()
      .filter((v) => /^zh/i.test(v.lang) || /chinese|中文|普通话/i.test(v.name))
      .map((v) => ({ uri: v.voiceURI, label: `${v.name}（${v.lang}）` }))
  } catch { return [] }
}

export interface DocSpeechHandlers {
  onSegment?: (index: number, seg: DocSpeakSegment) => void
  onPlaying?: (playing: boolean) => void
  onFinish?: () => void
  onError?: (reason: string) => void
}

/** 朗读播放器:按段切句顺序播报,支持暂停 / 继续 / 停止 / 跳段 / 变速变声重播当前段。 */
export class DocSpeechPlayer {
  private index = -1
  private chunks: string[] = []
  private chunkIndex = 0
  private state: 'idle' | 'playing' | 'paused' = 'idle'
  private runId = 0

  constructor(
    private engine: SpeechEngine,
    private segments: DocSpeakSegment[],
    private opts: SpeechEngineOptions,
    private handlers: DocSpeechHandlers = {},
  ) {}

  get currentIndex(): number { return this.index }
  get isActive(): boolean { return this.state !== 'idle' }
  get isPlaying(): boolean { return this.state === 'playing' }
  get isPaused(): boolean { return this.state === 'paused' }
  get currentSegment(): DocSpeakSegment | null { return this.segments[this.index] || null }

  start(fromIndex = 0) {
    if (!this.segments.length) return
    this.runId++
    this.loadSegment(clampIndex(fromIndex, this.segments.length))
    this.state = 'playing'
    this.handlers.onPlaying?.(true)
    this.speakChunk(this.runId)
  }

  pause() {
    if (this.state !== 'playing') return
    this.engine.pause()
    this.state = 'paused'
    this.handlers.onPlaying?.(false)
  }

  resume() {
    if (this.state !== 'paused') return
    this.engine.resume()
    this.state = 'playing'
    this.handlers.onPlaying?.(true)
  }

  stop() {
    this.runId++
    if (this.state === 'idle') return
    this.engine.cancel()
    this.state = 'idle'
    this.handlers.onPlaying?.(false)
  }

  /** 直接跳到指定段并从头播放（上一段 / 下一段用）；暂停或未开始时也会进入播放。 */
  jumpTo(index: number) {
    if (!this.segments.length) return
    this.runId++
    this.loadSegment(clampIndex(index, this.segments.length))
    this.state = 'playing'
    this.handlers.onPlaying?.(true)
    this.engine.cancel()
    this.speakChunk(this.runId)
  }

  setRate(rate: number) {
    if (!(rate > 0)) return
    this.opts.rate = rate
    this.restartIfPlaying()
  }

  setVoice(voiceURI: string) {
    this.opts.voiceURI = voiceURI
    this.restartIfPlaying()
  }

  private restartIfPlaying() {
    if (this.state !== 'playing') return
    const run = ++this.runId
    this.chunkIndex = 0
    this.engine.cancel()
    this.speakChunk(run)
  }

  private loadSegment(i: number) {
    this.index = i
    const seg = this.segments[i]
    const chunks = chunkSpeechText(seg?.text || '')
    this.chunks = chunks.length ? chunks : ['']
    this.chunkIndex = 0
    this.handlers.onSegment?.(i, seg)
  }

  private speakChunk(run: number) {
    if (run !== this.runId || this.state !== 'playing') return
    const seg = this.segments[this.index]
    if (!seg) return
    const text = this.chunks[this.chunkIndex] || ''
    if (!text) { this.advance(run); return }
    this.engine.speak(
      text,
      { ...this.opts },
      () => {
        if (run !== this.runId) return
        this.chunkIndex++
        if (this.chunkIndex >= this.chunks.length) this.advance(run)
        else this.speakChunk(run)
      },
      (reason) => {
        if (run !== this.runId) return
        if (reason === 'canceled' || reason === 'interrupted') return
        this.handlers.onError?.(reason)
        this.advance(run)
      },
    )
  }

  private advance(run: number) {
    if (run !== this.runId) return
    if (this.index + 1 >= this.segments.length) {
      this.state = 'idle'
      this.handlers.onPlaying?.(false)
      this.handlers.onFinish?.()
      return
    }
    this.loadSegment(this.index + 1)
    this.speakChunk(run)
  }
}

export interface ReadAssistPrefs {
  ttsRate: number
  ttsVoice: string
  autoScrollSpeed: number
}

export const READ_ASSIST_DEFAULTS: ReadAssistPrefs = { ttsRate: 1, ttsVoice: '', autoScrollSpeed: 36 }

export function normalizeReadAssistPrefs(raw: unknown): ReadAssistPrefs {
  const v = (raw && typeof raw === 'object' ? raw : {}) as Partial<ReadAssistPrefs>
  return {
    ttsRate: TTS_RATES.includes(v.ttsRate as (typeof TTS_RATES)[number]) ? Number(v.ttsRate) : READ_ASSIST_DEFAULTS.ttsRate,
    ttsVoice: typeof v.ttsVoice === 'string' ? v.ttsVoice : '',
    autoScrollSpeed: AUTO_SCROLL_SPEEDS.includes(v.autoScrollSpeed as (typeof AUTO_SCROLL_SPEEDS)[number])
      ? Number(v.autoScrollSpeed)
      : READ_ASSIST_DEFAULTS.autoScrollSpeed,
  }
}