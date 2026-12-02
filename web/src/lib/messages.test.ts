import { describe, expect, it } from 'vitest'
import { humanizeError } from './messages'

describe('humanizeError', () => {
  it('去掉冒号后的底层细节', () => {
    expect(humanizeError(500, '查询失败: sql: no rows in result set')).toBe('查询失败')
    expect(humanizeError(500, '保存配置失败: open C:\\x.json: Access is denied')).toBe('保存配置失败')
  })

  it('把技术短语翻成带动作的提示', () => {
    expect(humanizeError(400, '索引未启用')).toContain('系统设置')
    expect(humanizeError(400, '该路径已被排除')).toContain('排除列表')
    expect(humanizeError(403, '目标存储库为只读')).toContain('只读')
    expect(humanizeError(400, '保险箱未解锁')).toContain('解锁')
  })

  it('保留原本就通顺的中文短句', () => {
    expect(humanizeError(400, '原密码不正确')).toBe('原密码不正确')
    expect(humanizeError(404, '文件不存在')).toBe('文件不存在')
  })

  it('空白或非中文时按状态码兜底', () => {
    expect(humanizeError(401, '')).toContain('登录')
    expect(humanizeError(413, 'request entity too large')).toContain('大小')
    expect(humanizeError(418, 'teapot')).toBe('请求失败（HTTP 418）')
  })

  it('过长的中文串回落到状态码文案', () => {
    const long = '这是一段特别长的服务端错误说明'.repeat(5)
    expect(humanizeError(500, long)).toBe('服务端处理失败，请稍后重试')
  })
})
