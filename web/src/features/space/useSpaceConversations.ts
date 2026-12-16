import { conversations, type SpaceConversation } from '@/api/modules/space'
import { conversationSubtitle, conversationTitle, memberName } from './spaceModel'
import { localDeviceId } from '@/lib/device'

export function useSpaceConversations() {
const convs = ref<SpaceConversation[]>([])
const activeConvId = ref('')
const convLoading = ref(true)

const activeConv = computed(() => convs.value.find((c) => c.id === activeConvId.value) ?? null)

const chatTitle = computed(() => (activeConv.value ? conversationTitle(activeConv.value) : '对话空间'))
const chatMeta = computed(() => (activeConv.value ? conversationSubtitle(activeConv.value) : ''))
const chatInitial = computed(() => (chatTitle.value || '对话空间').slice(0, 1))

/** conv 省略 = 我的设备（self），保持旧接口兼容。 */
function convParam(id = activeConvId.value): string | undefined {
  return id && !id.startsWith('self') ? id : undefined
}

async function loadConversations(): Promise<void> {
  convLoading.value = true
  try {
    const r = await conversations()
    convs.value = r.items ?? []
  } catch {
    // 服务端尚未提供多会话接口时回落到「我的设备」单会话，保持旧行为仍可用。
    convs.value = [{ id: 'self', kind: 'self', title: '', members: [], last: null, unread: 0, updated: 0 }]
  } finally {
    convLoading.value = false
  }
  if (!activeConvId.value || !convs.value.some((c) => c.id === activeConvId.value)) {
    const self = convs.value.find((c) => c.kind === 'self')
    activeConvId.value = self?.id ?? convs.value[0]?.id ?? 'self'
  }
}

function senderLabel(m: SpaceMessage): string {
  const c = activeConv.value
  if (c && c.kind !== 'self') return memberName(c.members, m.sender)
  return m.sender || '我'
}

/** 消息落款：群聊/单聊显示「发送者名 · 设备名」，我的设备保持设备维度。 */
function metaWho(m: SpaceMessage): string {
  const who = senderLabel(m)
  const dev = (m.deviceName || '').trim()
  if (!activeConv.value || activeConv.value.kind === 'self') return who
  return dev ? `${who} · ${dev}` : who
}

function showMembers(): void {
  const c = activeConv.value
  if (!c || c.kind === 'self') {
    toast('我的设备：同一账号的 Web 与手机共用这条会话', 'ok')
    return
  }
  const names = c.members.map((mm) => mm.name || mm.key).join('、')
  toast(`${c.kind === 'group' ? '群聊成员' : '单聊'}：${names}`, 'ok')
}

function clearThread(): void {
  msgs.value = []
  cursor.value = 0
  reportedSeq = 0
  searchQ.value = ''
  searchHits.value = []
  failed.value = []
  exitSelect()
}

function selectConv(id: string): void {
  if (!id || id === activeConvId.value) return
  activeConvId.value = id
  clearThread()
  loading.value = true
  void loadLatest()
}

  return {
    convs, activeConvId, convLoading, activeConv,
    chatTitle, chatMeta, chatInitial,
    convParam, loadConversations, selectConv,
    senderLabel, metaWho, showMembers, clearThread,
  }
}
