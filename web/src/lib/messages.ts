// 服务端错误 → 用户可读文案。
// 服务端返回的错误多是「中文短语」或「中文短语: 底层细节」，这里统一做三件事：
//   1) 去掉冒号后面的底层细节（SQL / 文件系统调用等），避免把实现暴露给用户；
//   2) 把常见的「技术短语」翻译成带下一步动作的提示；
//   3) 兜底按 HTTP 状态码给一句人话。

/** 常见技术短语 → 可读提示（带下一步动作）。 */
const PHRASE_MAP: Array<[RegExp, string]> = [
  [/^路径无效$|^路径不合法$/, '路径不合法，请返回上一级后重试'],
  [/^该目录已被排除$|^该路径已被排除$/, '该路径在排除列表中，无法在这里操作'],
  [/^索引未启用$/, '索引尚未启用，请到「系统设置 → 存储与索引」开启后重试'],
  [/^目标存储库为只读$/, '目标存储库是只读的，请换一个位置'],
  [/^保险箱未解锁$/, '请先解锁隐私保险箱'],
  [/^收集箱未启用$/, '该收集箱未启用，请先到「上传收集箱」里开启'],
  [/^没有选中文件$/, '请先选择文件'],
  [/^需要密码$/, '该操作需要密码，请先输入'],
  [/^上传会话不存在$/, '上传会话已失效，请重新选择文件上传'],
  [/^任务不存在$/, '任务已结束或被清理，请刷新任务列表']
]

/** 状态码兜底文案。 */
const STATUS_TEXT: Record<number, string> = {
  400: '请求内容有误，请检查后重试',
  401: '登录状态已失效，请重新登录',
  403: '没有权限执行该操作',
  404: '目标不存在，可能已被移动或删除',
  405: '该操作不被支持',
  409: '操作冲突，请刷新后重试',
  413: '文件超过大小限制',
  429: '操作太频繁，请稍后再试',
  500: '服务端处理失败，请稍后重试',
  502: '服务暂时不可用，请稍后重试',
  503: '服务暂时不可用，请稍后重试'
}

/** 冒号后面的底层实现细节（sql/文件系统调用等）一律不展示。 */
const TECHNICAL_TAIL =
  /[：:]\s*(?:sql|open\b|open |rename|mkdir|mkfile|stat|delete|remove|read|write|insert|update|select|dial|listen|chmod|fsync|close|copy|move)\b[\s\S]*$/i

/**
 * 把服务端错误翻成用户能看懂、知道下一步该干什么的句子。
 * @param status HTTP 状态码
 * @param raw 服务端返回的原始错误字符串
 */
export function humanizeError(status: number, raw: string): string {
  const rawText = (raw ?? '').trim()
  const text = rawText.replace(TECHNICAL_TAIL, '').trim()

  for (const [re, friendly] of PHRASE_MAP) {
    if (re.test(text)) return friendly
  }

  // 已经是中文短句（没有技术尾巴）就直接用，避免破坏既有措辞
  if (text && /[\u4e00-\u9fa5]/.test(text) && text.length <= 40) return text

  return STATUS_TEXT[status] ?? `请求失败（HTTP ${status}）`
}
