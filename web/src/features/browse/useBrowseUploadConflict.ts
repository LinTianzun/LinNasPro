// 上传同名冲突:服务端上传完成是 .part 直接 rename 到目标名,同名会被静默覆盖;
// 所以进队列之前先比对当前目录,重名时让用户选 覆盖 / 跳过 / 自动改名(可记住选择)。
import { ref } from 'vue'
import { conflictNames, resolveUploadConflicts, type ConflictMode } from '@/lib/uploadConflict'
import { toast } from '@/stores/toast'
import { useBrowseStore } from '@/stores/browse'
import { useUploadStore } from '@/stores/upload'

export function useBrowseUploadConflict() {
  const store = useBrowseStore()
  const up = useUploadStore()

  const CONFLICT_KEY = 'linnas_upload_conflict'
  const CONFLICT_MODES: { value: ConflictMode; label: string; desc: string }[] = [
    { value: 'rename', label: '自动改名', desc: '两个都保留,新文件存为「名称 (1).ext」' },
    { value: 'overwrite', label: '覆盖', desc: '替换同名文件,原文件内容会丢失' },
    { value: 'skip', label: '跳过', desc: '同名文件不上传,其余照常' },
  ]
  const conflictOpen = ref(false)
  const conflictFiles = ref<File[]>([])
  const conflictTarget = ref('')
  const conflictList = ref<string[]>([])
  const conflictMode = ref<ConflictMode>('rename')
  const conflictRemember = ref(false)

  function readRememberedConflictMode(): ConflictMode | null {
    try {
      const v = localStorage.getItem(CONFLICT_KEY)
      return v === 'rename' || v === 'skip' || v === 'overwrite' ? v : null
    } catch {
      return null
    }
  }

  /** 加入上传队列的唯一入口:有同名文件时先弹窗,没有就直接开始。 */
  function requestUpload(files: File[], dir: string) {
    if (!files.length) return
    const clashes = conflictNames(
      files.map((f) => f.name),
      store.entries.map((e) => e.name),
    )
    if (!clashes.length) {
      up.addFiles(files, dir)
      return
    }
    const remembered = readRememberedConflictMode()
    if (remembered) {
      applyUploadPlan(files, dir, remembered)
      return
    }
    conflictFiles.value = files
    conflictTarget.value = dir
    conflictList.value = clashes
    conflictMode.value = 'rename'
    conflictRemember.value = false
    conflictOpen.value = true
  }

  function applyUploadPlan(files: File[], dir: string, mode: ConflictMode) {
    const plan = resolveUploadConflicts(
      files.map((f) => ({ file: f, name: f.name })),
      store.entries.map((e) => e.name),
      mode,
    )
    if (plan.kept.length) up.addFiles(plan.kept.map((k) => k.file), dir, plan.kept.map((k) => k.name))
    if (plan.skipped.length) {
      toast(`已跳过 ${plan.skipped.length} 个同名文件`, 'info')
    } else if (plan.renamed.length) {
      const first = plan.renamed[0]
      const more = plan.renamed.length > 1 ? ` 等 ${plan.renamed.length} 个` : ''
      toast(`同名文件已改名上传:${first.from} → ${first.to}${more}`, 'ok')
    }
  }

  function confirmUploadConflict() {
    const files = conflictFiles.value
    const dir = conflictTarget.value
    const mode = conflictMode.value
    if (conflictRemember.value) {
      try {
        localStorage.setItem(CONFLICT_KEY, mode)
      } catch {
        // 隐私模式下写不了,忽略即可
      }
    }
    conflictOpen.value = false
    conflictFiles.value = []
    applyUploadPlan(files, dir, mode)
  }

  function cancelUploadConflict() {
    conflictOpen.value = false
    conflictFiles.value = []
  }

  return {
    CONFLICT_MODES,
    conflictOpen, conflictFiles, conflictTarget, conflictList, conflictMode, conflictRemember,
    requestUpload, confirmUploadConflict, cancelUploadConflict,
  }
}
