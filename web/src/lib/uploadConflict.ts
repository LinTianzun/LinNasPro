/**
 * 上传同名冲突的纯逻辑(与 Go 服务端 `uniqueName` 同一套命名规则)。
 *
 * 服务端上传完成时是直接 `os.Rename(.part → 目标名)`,同名会被静默覆盖;
 * 所以冲突必须在「加入上传队列之前」由前端决定:覆盖 / 跳过 / 自动改名。
 */
export type ConflictMode = 'rename' | 'skip' | 'overwrite'

export interface UploadCandidate {
  file: File
  /** 上传时使用的文件名(默认取 file.name) */
  name: string
}

export interface ConflictPlan {
  /** 真正要上传的文件(已按模式改名/过滤) */
  kept: UploadCandidate[]
  /** 被跳过的文件名 */
  skipped: string[]
  /** 自动改名的映射,便于提示用户 */
  renamed: { from: string; to: string }[]
  /** 与目标目录已有文件重名的文件名 */
  conflicts: string[]
}

/** 拆主名与扩展名(隐藏文件如 `.env` 视为整体,避免变成 `.env (1)`)。 */
export function splitExt(name: string): { base: string; ext: string } {
  const i = name.lastIndexOf('.')
  if (i <= 0) return { base: name, ext: '' }
  return { base: name.slice(0, i), ext: name.slice(i) }
}

/** 目标目录里挑一个不冲突的名字:`名称 (1).ext`、`名称 (2).ext` … */
export function uniqueName(name: string, taken: Set<string>): string {
  if (!taken.has(name)) return name
  const { base, ext } = splitExt(name)
  for (let i = 1; ; i++) {
    const cand = `${base} (${i})${ext}`
    if (!taken.has(cand)) return cand
  }
}

/** 找出这批文件里与目标目录重名的名字(批内重名也算)。 */
export function conflictNames(names: string[], existing: Iterable<string>): string[] {
  const taken = new Set(existing)
  const out: string[] = []
  for (const n of names) {
    if (taken.has(n)) out.push(n)
    taken.add(n)
  }
  return out
}

/**
 * 按模式把候选文件整理成最终上传计划。
 * - rename:冲突的自动改名(批内重名也改名),不覆盖任何已有文件
 * - skip:冲突的直接不上传
 * - overwrite:保留原名,由服务端覆盖已有文件
 */
export function resolveUploadConflicts(
  files: UploadCandidate[],
  existing: Iterable<string>,
  mode: ConflictMode,
): ConflictPlan {
  const taken = new Set(existing)
  const plan: ConflictPlan = { kept: [], skipped: [], renamed: [], conflicts: [] }
  for (const f of files) {
    if (!taken.has(f.name)) {
      taken.add(f.name)
      plan.kept.push(f)
      continue
    }
    plan.conflicts.push(f.name)
    if (mode === 'skip') {
      plan.skipped.push(f.name)
      continue
    }
    if (mode === 'overwrite') {
      plan.kept.push(f)
      continue
    }
    const next = uniqueName(f.name, taken)
    taken.add(next)
    plan.kept.push({ file: f.file, name: next })
    plan.renamed.push({ from: f.name, to: next })
  }
  return plan
}
