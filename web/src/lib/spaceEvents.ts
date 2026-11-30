// 对话空间 SSE 的增量解析(便于 Vitest 覆盖):按空行切分事件块,
// 忽略注释(: ping)与 retry 行,只保留 {"type","seq"} 数据。

export type SpaceEventType = 'message' | 'delete' | 'catchup'

export interface SpaceEvent {
  type: SpaceEventType
  seq: number
}

const TYPES: SpaceEventType[] = ['message', 'delete', 'catchup']

/** 解析一个完整 SSE 事件块(不含结尾空行);非数据块返回 null。 */
function parseBlock(block: string): SpaceEvent | null {
  const data: string[] = []
  for (const line of block.split('\n')) {
    if (line.startsWith('data:')) data.push(line.slice(5).trim())
  }
  if (data.length === 0) return null
  try {
    const v: unknown = JSON.parse(data.join('\n'))
    if (!v || typeof v !== 'object') return null
    const { type, seq } = v as { type?: unknown; seq?: unknown }
    if (typeof type !== 'string' || !TYPES.includes(type as SpaceEventType)) return null
    if (typeof seq !== 'number' || !Number.isFinite(seq) || seq <= 0) return null
    return { type: type as SpaceEventType, seq }
  } catch {
    return null
  }
}

/**
 * 消费一段流式文本,返回已完整的事件与仍未结束的缓冲。
 * 服务端事件以 "\n\n" 分隔,心跳为 ": ping\n\n"。
 */
export function parseSseChunk(buffer: string): { events: SpaceEvent[]; rest: string } {
  const events: SpaceEvent[] = []
  let rest = buffer.replace(/\r\n/g, '\n')
  let idx = rest.indexOf('\n\n')
  while (idx >= 0) {
    const block = rest.slice(0, idx)
    rest = rest.slice(idx + 2)
    const ev = parseBlock(block)
    if (ev) events.push(ev)
    idx = rest.indexOf('\n\n')
  }
  return { events, rest }
}
