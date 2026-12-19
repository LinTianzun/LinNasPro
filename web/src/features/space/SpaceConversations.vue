<script setup lang="ts">
// 对话空间会话侧栏：分组「我的设备 / 单聊 / 群聊」、未读角标、新建会话。
// 新建会话：按账号分组勾选（账号自动带出其设备），group 至少 2 人、direct 只能 1 人，标题可选。
// 重命名 / 退出 / 删除均由服务端按 owner 权限校验，失败在这里 toast 提示。
// 注意：可点击的行用 role="button" 的 div，避免新增裸 <button>（styleGuard 棘轮只减不增）。
import { computed, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnModal from '@/components/ui/LnModal.vue'
import {
  createConversation,
  deleteConversation,
  leaveConversation,
  setSpaceConvFlags,
  spacePeers,
  updateConversation,
  type SpaceConversation,
  type SpacePeerAccount,
} from '@/api/modules/space'
import { unreadBadge } from '@/lib/space'
import { toast } from '@/stores/toast'
import {
  conversationSubtitle,
  conversationTitle,
  filterConversations,
  groupConversations,
  lastMessageSnippet,
  newConversationCandidates,
} from './spaceModel'

const props = withDefaults(
  defineProps<{
    conversations: SpaceConversation[]
    activeId: string
    loading?: boolean
  }>(),
  { loading: false },
)

const emit = defineEmits<{
  select: [id: string]
  changed: []
}>()

/** 会话筛选（纯前端）：按标题 / 成员名 / 最近消息摘要匹配，大小写不敏感。 */
const filterQ = ref('')
const visibleConversations = computed(() => filterConversations(props.conversations, filterQ.value))
const grouped = computed(() => groupConversations(visibleConversations.value))

const AV_TONES = [
  'linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 55%, #7c3aed))',
  'linear-gradient(135deg, var(--l-success), color-mix(in srgb, var(--l-success) 55%, #0ea5e9))',
  'linear-gradient(135deg, var(--l-amber), color-mix(in srgb, var(--l-amber) 55%, #f97316))',
  'linear-gradient(135deg, color-mix(in srgb, var(--l-primary) 70%, var(--l-ink)), var(--l-primary))',
]
function avTone(name: string): string {
  let h = 0
  for (let i = 0; i < name.length; i += 1) h = (h * 31 + name.charCodeAt(i)) % 9973
  return AV_TONES[h % AV_TONES.length]
}
function titleOf(cv: SpaceConversation): string {
  return conversationTitle(cv)
}
function initialOf(cv: SpaceConversation): string {
  return (titleOf(cv) || '会').slice(0, 1)
}

function errText(e: unknown, fallback = '操作失败'): string {
  return e instanceof Error && e.message ? e.message : fallback
}

function select(id: string): void {
  emit('select', id)
}

// ---------- 新建会话 ----------
const newOpen = ref(false)
const peers = ref<SpacePeerAccount[]>([])
const peersLoading = ref(false)
const newKind = ref<'direct' | 'group'>('group')
const newTitle = ref('')
const pickedKeys = ref<string[]>([])
const creating = ref(false)

/** 候选分两组：「账号」（Self=false 的其他账号）与「我的设备」（Self=true 项下的 devices）。 */
const newCandidates = computed(() => newConversationCandidates(peers.value))

const canCreate = computed(() => {
  if (newKind.value === 'direct') return pickedKeys.value.length === 1
  return pickedKeys.value.length >= 2
})

function openNew(): void {
  newOpen.value = true
  newKind.value = 'group'
  newTitle.value = ''
  pickedKeys.value = []
  peers.value = []
  void loadPeers()
}

async function loadPeers(): Promise<void> {
  peersLoading.value = true
  try {
    const r = await spacePeers()
    peers.value = r.accounts ?? []
  } catch (e) {
    toast(errText(e, '读取可发起的账号失败'), 'err')
  } finally {
    peersLoading.value = false
  }
}

function setKind(kind: 'direct' | 'group'): void {
  newKind.value = kind
  if (kind === 'direct' && pickedKeys.value.length > 1) {
    pickedKeys.value = pickedKeys.value.slice(0, 1)
  }
}

function toggleAccount(key: string): void {
  if (newKind.value === 'direct') {
    // 单聊只能选一个：点已选中的取消，点其他替换。
    pickedKeys.value = pickedKeys.value[0] === key ? [] : [key]
    return
  }
  const cur = pickedKeys.value
  pickedKeys.value = cur.includes(key) ? cur.filter((k) => k !== key) : [...cur, key]
}

async function submitCreate(): Promise<void> {
  if (!canCreate.value || creating.value) {
    toast(newKind.value === 'direct' ? '单聊请选择 1 个账号' : '群聊请至少选择 2 个账号', 'info')
    return
  }
  creating.value = true
  try {
    const cv = await createConversation({
      kind: newKind.value,
      members: pickedKeys.value,
      title: newKind.value === 'group' && newTitle.value.trim() ? newTitle.value.trim() : undefined,
    })
    newOpen.value = false
    toast(newKind.value === 'direct' ? '已创建单聊' : '已创建群聊', 'ok')
    emit('changed')
    if (cv && cv.id) emit('select', cv.id)
  } catch (e) {
    toast(errText(e, '创建会话失败'), 'err')
  } finally {
    creating.value = false
  }
}

// ---------- 重命名 / 退出 / 删除 ----------
const renameTarget = ref<SpaceConversation | null>(null)
const renameTitle = ref('')
const renaming = ref(false)

function openRename(cv: SpaceConversation): void {
  renameTarget.value = cv
  renameTitle.value = cv.title || ''
}

async function submitRename(): Promise<void> {
  const cv = renameTarget.value
  if (!cv || renaming.value) return
  const title = renameTitle.value.trim()
  renaming.value = true
  try {
    await updateConversation({ id: cv.id, title })
    renameTarget.value = null
    toast('已更新会话标题', 'ok')
    emit('changed')
  } catch (e) {
    toast(errText(e, '重命名失败（仅创建者可改）'), 'err')
  } finally {
    renaming.value = false
  }
}

const actionMode = ref<'' | 'leave' | 'delete'>('')
const actionTarget = ref<SpaceConversation | null>(null)
const acting = ref(false)

function openAction(cv: SpaceConversation, mode: 'leave' | 'delete'): void {
  actionTarget.value = cv
  actionMode.value = mode
}

async function submitAction(): Promise<void> {
  const cv = actionTarget.value
  const mode = actionMode.value
  if (!cv || !mode || acting.value) return
  acting.value = true
  try {
    if (mode === 'delete') await deleteConversation(cv.id)
    else await leaveConversation(cv.id)
    toast(mode === 'delete' ? '会话已删除' : '已退出会话', 'ok')
    actionTarget.value = null
    actionMode.value = ''
    emit('changed')
  } catch (e) {
    toast(errText(e, mode === 'delete' ? '删除失败（仅创建者可删除）' : '退出失败'), 'err')
  } finally {
    acting.value = false
  }
}

// 每行右侧「更多」菜单：同一时刻只展开一个。
const menuId = ref('')
function toggleMenu(id: string): void {
  menuId.value = menuId.value === id ? '' : id
}

/** self 会话的 id 前缀;服务端 conv 省略等价 self。 */
function convParam(cv: SpaceConversation): string | undefined {
  return cv.id.startsWith('self') ? undefined : cv.id
}
/** 会话置顶 / 标为未读,落服务端后刷新会话列表。 */
async function toggleConvFlag(cv: SpaceConversation, key: 'pinned' | 'unread'): Promise<void> {
  menuId.value = ''
  const flags = key === 'pinned'
    ? { pinned: !cv.pinned }
    : { unread: (cv.unread ?? 0) < 1 }
  try {
    await setSpaceConvFlags(convParam(cv), flags)
    emit('changed')
    toast(key === 'pinned' ? (cv.pinned ? '已取消置顶会话' : '已置顶会话') : '已标为未读', 'ok')
  } catch (e) {
    toast(errText(e, '操作失败'), 'err')
  }
}
</script>

<template>
  <aside class="spc">
    <div class="spc__hd">
      <span class="spc__hd-title">会话 <em class="spc__hd-count">{{ conversations.length }}</em></span>
      <LnBtn size="sm" variant="ghost" icon="plus" title="新建会话" @click="openNew">新建</LnBtn>
    </div>

    <div class="spc__filter">
      <LnIcon name="search" :size="14" class="spc__filter-ic" />
      <input v-model="filterQ" class="spc__filter-in" type="search" placeholder="筛选会话..." />
      <span v-if="filterQ" role="button" tabindex="0" class="spc__filter-x" title="清空筛选" @click="filterQ = ''" @keydown.enter.stop.prevent="filterQ = ''">
        <LnIcon name="x" :size="13" />
      </span>
    </div>

    <div class="spc__body">
      <LnEmptyState
        v-if="!loading && visibleConversations.length === 0 && filterQ"
        compact
        icon="search"
        title="没有匹配的会话"
        hint="换个关键词试试。"
      />
      <LnEmptyState
        v-else-if="!loading && conversations.length === 0"
        compact
        icon="chat"
        title="还没有会话"
        hint="点右上角「新建」发起单聊或群聊。"
      />

      <section v-if="grouped.self.length" class="spc__group">
        <p class="spc__group-hd">我的设备</p>
        <div
          v-for="cv in grouped.self"
          :key="cv.id"
          class="spc__row"
          :class="{ on: cv.id === activeId }"
          role="button"
          tabindex="0"
          @click="select(cv.id)"
          @keydown.enter.prevent="select(cv.id)"
        >
          <span class="spc__av" :style="{ background: avTone(titleOf(cv)) }">{{ initialOf(cv) }}</span>
          <span class="spc__tx">
            <b>{{ titleOf(cv) }}<LnIcon v-if="cv.pinned" name="pin" :size="11" class="spc__pin" /></b>
            <small>{{ lastMessageSnippet(cv) || conversationSubtitle(cv) }}</small>
          </span>
          <span v-if="unreadBadge(cv.unread)" class="spc__badge">{{ unreadBadge(cv.unread) }}</span>
          <span class="spc__more" role="button" tabindex="0" title="更多" @click.stop="toggleMenu(cv.id)" @keydown.enter.stop.prevent="toggleMenu(cv.id)">
            <LnIcon name="more" :size="15" />
          </span>
          <div v-if="menuId === cv.id" class="spc__menu" @click.stop>
            <span role="button" tabindex="0" class="spc__menu-item" @click="toggleConvFlag(cv, 'pinned')">{{ cv.pinned ? '取消置顶' : '置顶会话' }}</span>
            <span role="button" tabindex="0" class="spc__menu-item" @click="toggleConvFlag(cv, 'unread')">标为未读</span>
          </div>
        </div>
      </section>

      <section v-if="grouped.direct.length" class="spc__group">
        <p class="spc__group-hd">单聊</p>
        <div
          v-for="cv in grouped.direct"
          :key="cv.id"
          class="spc__row"
          :class="{ on: cv.id === activeId }"
          role="button"
          tabindex="0"
          @click="select(cv.id)"
          @keydown.enter.prevent="select(cv.id)"
        >
          <span class="spc__av" :style="{ background: avTone(titleOf(cv)) }">{{ initialOf(cv) }}</span>
          <span class="spc__tx">
            <b>{{ titleOf(cv) }}<LnIcon v-if="cv.pinned" name="pin" :size="11" class="spc__pin" /></b>
            <small>{{ lastMessageSnippet(cv) || conversationSubtitle(cv) }}</small>
          </span>
          <span v-if="unreadBadge(cv.unread)" class="spc__badge">{{ unreadBadge(cv.unread) }}</span>
          <span class="spc__more" role="button" tabindex="0" title="更多" @click.stop="toggleMenu(cv.id)" @keydown.enter.stop.prevent="toggleMenu(cv.id)">
            <LnIcon name="more" :size="15" />
          </span>
          <div v-if="menuId === cv.id" class="spc__menu" @click.stop>
            <span role="button" tabindex="0" class="spc__menu-item" @click="toggleConvFlag(cv, 'pinned')">{{ cv.pinned ? '取消置顶' : '置顶会话' }}</span>
            <span role="button" tabindex="0" class="spc__menu-item" @click="toggleConvFlag(cv, 'unread')">标为未读</span>
            <span role="button" tabindex="0" class="spc__menu-item" @click="openRename(cv); menuId = ''">重命名</span>
            <span role="button" tabindex="0" class="spc__menu-item spc__menu-item--danger" @click="openAction(cv, 'leave'); menuId = ''">退出</span>
            <span role="button" tabindex="0" class="spc__menu-item spc__menu-item--danger" @click="openAction(cv, 'delete'); menuId = ''">删除</span>
          </div>
        </div>
      </section>

      <section v-if="grouped.group.length" class="spc__group">
        <p class="spc__group-hd">群聊</p>
        <div
          v-for="cv in grouped.group"
          :key="cv.id"
          class="spc__row"
          :class="{ on: cv.id === activeId }"
          role="button"
          tabindex="0"
          @click="select(cv.id)"
          @keydown.enter.prevent="select(cv.id)"
        >
          <span class="spc__av" :style="{ background: avTone(titleOf(cv)) }">{{ initialOf(cv) }}</span>
          <span class="spc__tx">
            <b>{{ titleOf(cv) }}<LnIcon v-if="cv.pinned" name="pin" :size="11" class="spc__pin" /></b>
            <small>{{ lastMessageSnippet(cv) || conversationSubtitle(cv) }}</small>
          </span>
          <span v-if="unreadBadge(cv.unread)" class="spc__badge">{{ unreadBadge(cv.unread) }}</span>
          <span class="spc__more" role="button" tabindex="0" title="更多" @click.stop="toggleMenu(cv.id)" @keydown.enter.stop.prevent="toggleMenu(cv.id)">
            <LnIcon name="more" :size="15" />
          </span>
          <div v-if="menuId === cv.id" class="spc__menu" @click.stop>
            <span role="button" tabindex="0" class="spc__menu-item" @click="toggleConvFlag(cv, 'pinned')">{{ cv.pinned ? '取消置顶' : '置顶会话' }}</span>
            <span role="button" tabindex="0" class="spc__menu-item" @click="toggleConvFlag(cv, 'unread')">标为未读</span>
            <span role="button" tabindex="0" class="spc__menu-item" @click="openRename(cv); menuId = ''">重命名</span>
            <span role="button" tabindex="0" class="spc__menu-item spc__menu-item--danger" @click="openAction(cv, 'leave'); menuId = ''">退出</span>
            <span role="button" tabindex="0" class="spc__menu-item spc__menu-item--danger" @click="openAction(cv, 'delete'); menuId = ''">删除</span>
          </div>
        </div>
      </section>
    </div>

    <!-- 新建会话 -->
    <LnModal :model-value="newOpen" title="新建会话" width="440px" @update:model-value="newOpen = $event">
      <div class="spc__new">
        <div class="spc__kind">
          <LnBtn size="sm" :variant="newKind === 'group' ? 'primary' : 'tonal'" @click="setKind('group')">群聊</LnBtn>
          <LnBtn size="sm" :variant="newKind === 'direct' ? 'primary' : 'tonal'" @click="setKind('direct')">单聊</LnBtn>
          <span class="spc__kind-hint">{{ newKind === 'group' ? '至少选择 2 个成员' : '选择 1 个成员' }}</span>
        </div>

        <label v-if="newKind === 'group'" class="spc__field">
          <span class="spc__field-lb">群聊标题（可选）</span>
          <input v-model="newTitle" class="spc__input" type="text" maxlength="40" placeholder="不填则按成员自动生成" />
        </label>

        <p class="spc__pick-hd">选择成员</p>
        <div v-if="peersLoading" class="spc__pick-loading">正在读取账号…</div>
        <LnEmptyState
          v-else-if="newCandidates.accounts.length === 0 && newCandidates.devices.length === 0"
          compact
          icon="users"
          title="暂无可发起的账号或设备"
          hint="单机模式下只有你自己，无法发起单聊或群聊。"
        />
        <div v-else class="spc__pick-list">
          <template v-if="newCandidates.accounts.length">
            <p class="spc__pick-sub">账号</p>
            <div
              v-for="acc in newCandidates.accounts"
              :key="acc.key"
              class="spc__peer"
              :class="{ on: pickedKeys.includes(acc.key) }"
              role="checkbox"
              :aria-checked="pickedKeys.includes(acc.key)"
              tabindex="0"
              @click="toggleAccount(acc.key)"
              @keydown.enter.prevent="toggleAccount(acc.key)"
              @keydown.space.prevent="toggleAccount(acc.key)"
            >
              <span class="spc__peer-check" :class="{ on: pickedKeys.includes(acc.key) }">
                <LnIcon v-if="pickedKeys.includes(acc.key)" name="check" :size="13" />
              </span>
              <span class="spc__peer-main">
                <b>{{ acc.name }}</b>
                <small>账号</small>
              </span>
            </div>
          </template>

          <template v-if="newCandidates.devices.length">
            <p class="spc__pick-sub">我的设备</p>
            <div
              v-for="dev in newCandidates.devices"
              :key="dev.key"
              class="spc__peer"
              :class="{ on: pickedKeys.includes(dev.key) }"
              role="checkbox"
              :aria-checked="pickedKeys.includes(dev.key)"
              tabindex="0"
              @click="toggleAccount(dev.key)"
              @keydown.enter.prevent="toggleAccount(dev.key)"
              @keydown.space.prevent="toggleAccount(dev.key)"
            >
              <span class="spc__peer-check" :class="{ on: pickedKeys.includes(dev.key) }">
                <LnIcon v-if="pickedKeys.includes(dev.key)" name="check" :size="13" />
              </span>
              <span class="spc__peer-main">
                <b>{{ dev.name }}</b>
                <small>{{ dev.platform || '设备' }}</small>
              </span>
            </div>
          </template>
        </div>
      </div>
      <template #footer>
        <LnBtn variant="ghost" @click="newOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :disabled="!canCreate" :loading="creating" @click="submitCreate">创建</LnBtn>
      </template>
    </LnModal>

    <!-- 重命名 -->
    <LnModal :model-value="!!renameTarget" title="重命名会话" width="400px" @update:model-value="renameTarget = null">
      <label class="spc__field">
        <span class="spc__field-lb">会话标题</span>
        <input v-model="renameTitle" class="spc__input" type="text" maxlength="40" placeholder="输入新的标题" />
      </label>
      <template #footer>
        <LnBtn variant="ghost" @click="renameTarget = null">取消</LnBtn>
        <LnBtn variant="primary" :loading="renaming" @click="submitRename">保存</LnBtn>
      </template>
    </LnModal>

    <!-- 退出 / 删除确认 -->
    <LnModal
      :model-value="!!actionMode"
      :title="actionMode === 'delete' ? '删除会话' : '退出会话'"
      width="400px"
      @update:model-value="actionMode = ''; actionTarget = null"
    >
      <p class="spc__confirm">
        <template v-if="actionMode === 'delete'">删除后该会话及成员关系将移除，成员将不再看到会话。仅创建者可删除。</template>
        <template v-else>退出后将不再接收该会话的新消息；创建者退出等同于删除群聊。</template>
      </p>
      <template #footer>
        <LnBtn variant="ghost" @click="actionMode = ''; actionTarget = null">取消</LnBtn>
        <LnBtn :variant="actionMode === 'delete' ? 'danger' : 'primary'" :loading="acting" @click="submitAction">
          {{ actionMode === 'delete' ? '删除' : '退出' }}
        </LnBtn>
      </template>
    </LnModal>
  </aside>
</template>

<style scoped>
.spc {
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-right: var(--stroke) solid var(--l-outline);
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-surface) 96%, var(--l-ink));
}
.spc__hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  padding: 8px 10px;
  border-bottom: var(--stroke) solid var(--l-outline);
}
.spc__hd-title { font-size: var(--fs-sm); font-weight: 700; display: flex; align-items: center; gap: 6px; }
.spc__hd-count {
  font-style: normal;
  font-size: var(--fs-xs);
  font-weight: 600;
  color: var(--l-text-dim);
  background: var(--l-surface-high);
  border-radius: var(--radius-pill);
  padding: 1px 7px;
}
.spc__filter {
  position: relative;
  display: flex;
  align-items: center;
  margin: 8px 8px 2px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
}
.spc__filter:focus-within { border-color: var(--l-primary); }
.spc__filter-ic { position: absolute; left: 9px; color: var(--l-text-dim); pointer-events: none; }
.spc__filter-in {
  width: 100%;
  height: 32px;
  padding: 0 28px 0 30px;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--l-text);
  font-size: var(--fs-sm);
}
.spc__filter-x {
  position: absolute;
  right: 7px;
  width: 20px;
  height: 20px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  cursor: pointer;
}
.spc__filter-x:hover { background: var(--l-surface); color: var(--l-text); }
.spc__body { flex: 1; min-height: 0; overflow-y: auto; padding: 8px; display: flex; flex-direction: column; gap: 6px; }
.spc__group { display: flex; flex-direction: column; gap: 2px; }
.spc__group-hd {
  padding: 6px 8px 2px;
  font-size: var(--fs-xs);
  font-weight: 600;
  letter-spacing: 0.03em;
  color: var(--l-text-dim);
}

.spc__row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  min-width: 0;
  padding: 7px 8px;
  border-radius: var(--radius-sm);
  cursor: pointer;
  color: var(--l-text);
  border: var(--stroke) solid transparent;
  outline: none;
}
.spc__row:hover { background: var(--l-surface-high); }
.spc__row:focus-visible { border-color: var(--l-primary); }
.spc__row.on {
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 14%, var(--l-surface));
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: color-mix(in srgb, var(--l-primary) 30%, transparent);
}
.spc__av {
  flex: none;
  width: 30px;
  height: 30px;
  border-radius: var(--radius-sm);
  display: grid;
  place-items: center;
  color: #fff;
  font-size: var(--fs-sm);
  font-weight: 700;
}
.spc__tx { display: flex; flex-direction: column; min-width: 0; flex: 1; }
.spc__tx b {
  font-size: var(--fs-sm);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.spc__tx small {
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.spc__badge {
  flex: none;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: var(--radius-pill);
  background: var(--l-danger);
  color: #fff;
  font-size: var(--fs-xs);
  font-weight: 700;
  display: grid;
  place-items: center;
}
.spc__more {
  flex: none;
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  color: var(--l-text-dim);
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease);
}
.spc__row:hover .spc__more,
.spc__row.on .spc__more { opacity: 1; }
.spc__more:hover { background: var(--l-surface); color: var(--l-text); }
@media (hover: none) { .spc__more { opacity: 1; } }

.spc__menu {
  position: absolute;
  top: 34px;
  right: 6px;
  z-index: 5;
  min-width: 108px;
  padding: 4px;
  border-radius: var(--radius-md);
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  box-shadow: var(--sh-2);
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.spc__menu-item {
  padding: 7px 10px;
  border-radius: var(--radius-sm);
  font-size: var(--fs-sm);
  color: var(--l-text);
  cursor: pointer;
}
.spc__menu-item:hover { background: var(--l-surface-high); }
.spc__menu-item--danger { color: var(--l-danger); }

/* 新建会话弹窗 */
.spc__new { display: flex; flex-direction: column; gap: var(--sp-3); }
.spc__kind { display: flex; align-items: center; gap: var(--sp-2); }
.spc__kind-hint { font-size: var(--fs-xs); color: var(--l-text-dim); }
.spc__field { display: flex; flex-direction: column; gap: 4px; }
.spc__field-lb { font-size: var(--fs-xs); color: var(--l-text-dim); }
.spc__input {
  height: 36px;
  padding: 0 10px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface-high);
  color: var(--l-text);
  font-size: var(--fs-sm);
  outline: none;
}
.spc__input:focus { border-color: var(--l-primary); }
.spc__pick-hd { font-size: var(--fs-xs); color: var(--l-text-dim); }
.spc__pick-sub { font-size: var(--fs-xs); font-weight: 600; color: var(--l-text-dim); margin: 6px 2px 2px; letter-spacing: 0.02em; }
.spc__pick-loading { padding: var(--sp-3); font-size: var(--fs-sm); color: var(--l-text-dim); }
.spc__pick-list { display: flex; flex-direction: column; gap: 4px; max-height: 260px; overflow-y: auto; }
.spc__peer {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 8px 10px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  cursor: pointer;
  outline: none;
}
.spc__peer:hover { background: var(--l-surface-high); }
.spc__peer.on {
  border-color: var(--l-primary);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: color-mix(in srgb, var(--l-primary) 12%, var(--l-surface));
}
.spc__peer:focus-visible { border-color: var(--l-primary); }
.spc__peer-check {
  flex: none;
  width: 18px;
  height: 18px;
  border-radius: 5px;
  border: var(--stroke) solid var(--l-outline);
  display: grid;
  place-items: center;
  color: var(--l-on-primary);
}
.spc__peer-check.on { background: var(--l-primary); border-color: var(--l-primary); }
.spc__peer-main { display: flex; flex-direction: column; min-width: 0; gap: 1px; }
.spc__peer-main b { font-size: var(--fs-sm); font-weight: 600; }
.spc__peer-main small { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.spc__confirm { font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.6; }

@media (max-width: 900px) {
  .spc { border-right: 0; border-bottom: var(--stroke) solid var(--l-outline); max-height: 220px; }
}
</style>
