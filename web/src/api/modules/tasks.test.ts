import { describe, expect, it } from 'vitest'
import { parseTaskSseChunk } from './tasks'

describe('parseTaskSseChunk', () => {
  it('解析单个完整事件', () => {
    const r = parseTaskSseChunk('event: task\ndata: {"type":"update","id":"tk1"}\n\n')
    expect(r.events).toEqual([{ type: 'update', id: 'tk1' }])
    expect(r.rest).toBe('')
  })

  it('没有结尾空行时不产出事件,剩余内容留到下次', () => {
    const r = parseTaskSseChunk('data: {"type":"remove","id":"tk2"}')
    expect(r.events).toEqual([])
    expect(r.rest).toBe('data: {"type":"remove","id":"tk2"}')
  })

  it('跨 chunk 拼接:首段不完整,次段补齐', () => {
    const first = parseTaskSseChunk('event: task\ndata: {"type":"update","id":"tk')
    expect(first.events).toEqual([])
    const second = parseTaskSseChunk(first.rest + '3"}\n\n')
    expect(second.events).toEqual([{ type: 'update', id: 'tk3' }])
    expect(second.rest).toBe('')
  })

  it('忽略心跳注释与 retry 行', () => {
    const r = parseTaskSseChunk(': ping\n\nretry: 3000\n\ndata: {"type":"update","id":"tk4"}\n\n')
    expect(r.events).toEqual([{ type: 'update', id: 'tk4' }])
  })

  it('忽略非法 / 未知类型事件', () => {
    const r = parseTaskSseChunk(
      'data: not-json\n\ndata: {"type":"delete","id":"x"}\n\ndata: {"type":"update"}\n\ndata: {"type":"remove","id":"tk5"}\n\n',
    )
    expect(r.events).toEqual([{ type: 'remove', id: 'tk5' }])
  })

  it('兼容 CRLF 行尾', () => {
    const r = parseTaskSseChunk('data: {"type":"update","id":"tk6"}\r\n\r\n')
    expect(r.events).toEqual([{ type: 'update', id: 'tk6' }])
  })

  it('一个缓冲里含多条事件', () => {
    const r = parseTaskSseChunk(
      'data: {"type":"update","id":"a"}\n\ndata: {"type":"remove","id":"b"}\n\n',
    )
    expect(r.events).toEqual([
      { type: 'update', id: 'a' },
      { type: 'remove', id: 'b' },
    ])
  })
})
