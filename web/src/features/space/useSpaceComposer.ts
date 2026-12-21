// 对话空间输入区:发送文字 / 上传附件 / 失败重试 / 拖拽粘贴上传 / 引用回复。
// 从 SpaceView.vue 拆出(纯重构),状态仍由调用方持有,这里只封装动作,方便单测与复用。
import { nextTick, ref, type Ref } from 'vue'
import {
  sendSpaceMessage,
  uploadSpaceAttachment,
  type SpaceMessage,
} from '@/api/modules/space'
import { clientIdForDevice } from '@/lib/space'
import { toast } from '@/stores/toast'

/** 发送失败待重试条目(沿用同一 clientId,服务端幂等)。 */
export interface FailedSend {
  clientId: string
  text: string
  replyTo?: number
  attachmentIds?: string[]
  file?: File
  error: string
  busy?: boolean
}

export interface SpaceComposerDeps {
  draft: Ref<string>
  sending: Ref<boolean>
  replyTarget: Ref<SpaceMessage | null>
  uploading: Ref<{ name: string; pct: number } | null>
  failed: Ref<FailedSend[]>
  fileInput: Ref<HTMLInputElement | null>
  draftEl: Ref<HTMLTextAreaElement | null>
  myDeviceId: string
  convParam: () => string | undefined
  applySent: (m: SpaceMessage) => void
  errText: (e: unknown, fallback?: string) => string
}

export function useSpaceComposer(deps: SpaceComposerDeps) {
  const {
    draft,
    sending,
    replyTarget,
    uploading,
    failed,
    fileInput,
    draftEl,
    myDeviceId,
    convParam,
    applySent,
    errText,
  } = deps

  async function sendText(): Promise<void> {
    const text = draft.value.trim()
    if (!text || sending.value) return
    const clientId = clientIdForDevice(myDeviceId)
    const replyTo = replyTarget.value?.seq
    sending.value = true
    try {
      const m = await sendSpaceMessage({ text, clientId, replyTo, conv: convParam() })
      draft.value = ''
      replyTarget.value = null
      applySent(m)
    } catch (e) {
      failed.value.push({ clientId, text, replyTo, error: errText(e, '发送失败') })
    } finally {
      sending.value = false
    }
  }

  function pickFiles(): void {
    fileInput.value?.click()
  }

  async function onFilesPicked(e: Event): Promise<void> {
    const input = e.target as HTMLInputElement
    const files = Array.from(input.files ?? [])
    input.value = ''
    for (const f of files) {
      await uploadAndSend(f)
    }
  }

  /** 上传一个文件,完成后自动作为一条消息发出(可带上输入框里的文字)。 */
  async function uploadAndSend(file: File): Promise<void> {
    if (uploading.value) {
      toast('请等待当前文件上传完成', 'info')
      return
    }
    const clientId = clientIdForDevice(myDeviceId)
    const text = draft.value.trim()
    const replyTo = replyTarget.value?.seq
    uploading.value = { name: file.name, pct: 0 }
    let att: { id: string } | null = null
    try {
      att = await uploadSpaceAttachment(file, (p) => {
        if (uploading.value) uploading.value.pct = p
      })
      const m = await sendSpaceMessage({
        text,
        clientId,
        replyTo,
        conv: convParam(),
        attachments: [att.id],
      })
      draft.value = ''
      replyTarget.value = null
      applySent(m)
    } catch (e) {
      failed.value.push({
        clientId,
        text,
        replyTo,
        attachmentIds: att ? [att.id] : undefined,
        file: att ? undefined : file,
        error: errText(e, '上传或发送失败'),
      })
    } finally {
      uploading.value = null
    }
  }

  async function retryFailed(f: FailedSend): Promise<void> {
    if (f.busy) return
    f.busy = true
    try {
      let ids = f.attachmentIds
      if (f.file) {
        const att = await uploadSpaceAttachment(f.file)
        ids = [att.id]
        f.attachmentIds = ids
        f.file = undefined
      }
      const m = await sendSpaceMessage({
        text: f.text,
        clientId: f.clientId,
        replyTo: f.replyTo,
        conv: convParam(),
        attachments: ids,
      })
      failed.value = failed.value.filter((x) => x !== f)
      if (replyTarget.value && replyTarget.value.seq === f.replyTo) replyTarget.value = null
      applySent(m)
    } catch (e) {
      f.error = errText(e, '重试失败')
    } finally {
      f.busy = false
    }
  }

  function discardFailed(f: FailedSend): void {
    failed.value = failed.value.filter((x) => x !== f)
  }

  function beginReply(m: SpaceMessage): void {
    replyTarget.value = m
    void nextTick(() => draftEl.value?.focus())
  }

  // 拖拽 / 粘贴上传
  const dragOver = ref(false)
  function onDrop(e: DragEvent): void {
    dragOver.value = false
    const files = Array.from(e.dataTransfer?.files ?? [])
    for (const f of files) void uploadAndSend(f)
  }
  function onPaste(e: ClipboardEvent): void {
    const files = Array.from(e.clipboardData?.files ?? [])
    const images = files.filter((f) => f.type.startsWith('image/'))
    for (const f of images) void uploadAndSend(f)
  }

  return {
    dragOver,
    sendText,
    pickFiles,
    onFilesPicked,
    uploadAndSend,
    retryFailed,
    discardFailed,
    beginReply,
    onDrop,
    onPaste,
  }
}