<script setup lang="ts">
// 系统设置弹窗:服务器名称 / 访问口令 / 安全与清理 / 告警阈值 / 网络唤醒 / 维护 / 系统信息。
// 用户管理(admin)在此内嵌为独立页签。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnModal from '@/components/ui/LnModal.vue'
import UsersPanel from './UsersPanel.vue'
import {
  settingsInfo, settingsUpdate, wolList, wolAdd, wolDelete, wolSend, maintenanceCleanup,
  type SettingsInfo, type WolHost,
} from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { useAuthStore } from '@/stores/auth'
import { useAppStore } from '@/stores/app'
import { cleanupSpace, getSpaceStatus, type SpaceStatus } from '@/api/modules/space'
import { fmtSize } from '@/lib/format'
import { SIZE_META, useUiStore, type UiSize } from '@/stores/ui'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const auth = useAuthStore()
const app = useAppStore()
const ui = useUiStore()
const TABS = ['常规', '网络唤醒', '对话空间', '维护', '系统信息', ...(auth.isAdmin ? (['用户'] as const) : [])]
const tab = ref<(typeof TABS)[number]>('常规')

const info = ref<SettingsInfo | null>(null)
const serverName = ref('')
const token = ref('')
const idleLock = ref(10080)
const trashDays = ref(30)
const cacheMB = ref(2048)
const refreshSec = ref(600)
const warnPct = ref(10)
const critPct = ref(3)
const spaceQuotaMB = ref(10240)
const spaceMaxFileMB = ref(5120)
const spaceRetentionDays = ref(0)
const spaceState = ref<SpaceStatus | null>(null)
const spaceCleaning = ref(false)
const saving = ref(false)

const hosts = ref<WolHost[]>([])
const wolName = ref('')
const wolMac = ref('')

watch(
  () => props.open,
  async (open) => {
    if (!open) return
    tab.value = '常规'
    try {
      const s = await settingsInfo()
      info.value = s
      serverName.value = s.serverName
      idleLock.value = s.idleLockMinutes
      trashDays.value = s.trashRetentionDays
      cacheMB.value = s.transcodeCacheMB
      refreshSec.value = s.indexRefreshSeconds
      warnPct.value = s.spaceWarnPercent
      critPct.value = s.spaceCriticalPercent
      spaceQuotaMB.value = s.spaceQuotaMB ?? 10240
      spaceMaxFileMB.value = s.spaceMaxFileMB ?? 5120
      spaceRetentionDays.value = s.spaceRetentionDays ?? 0
      token.value = ''
      const [w, space] = await Promise.all([wolList(), getSpaceStatus().catch(() => null)])
      hosts.value = w.hosts
      spaceState.value = space
    } catch (e) {
      toast(e instanceof Error ? e.message : '读取设置失败', 'err')
    }
  },
)

const dirty = computed(() =>
  info.value !== null &&
  (serverName.value !== info.value.serverName ||
    idleLock.value !== info.value.idleLockMinutes ||
    trashDays.value !== info.value.trashRetentionDays ||
    cacheMB.value !== info.value.transcodeCacheMB ||
    refreshSec.value !== info.value.indexRefreshSeconds ||
    warnPct.value !== info.value.spaceWarnPercent ||
    critPct.value !== info.value.spaceCriticalPercent ||
    spaceQuotaMB.value !== (info.value.spaceQuotaMB ?? 10240) ||
    spaceMaxFileMB.value !== (info.value.spaceMaxFileMB ?? 5120) ||
    spaceRetentionDays.value !== (info.value.spaceRetentionDays ?? 0) ||
    token.value !== ''),
)

async function save() {
  saving.value = true
  try {
    const patch: Record<string, unknown> = {
      serverName: serverName.value,
      idleLockMinutes: idleLock.value,
      trashRetentionDays: trashDays.value,
      transcodeCacheMB: cacheMB.value,
      indexRefreshSeconds: refreshSec.value,
      spaceWarnPercent: warnPct.value,
      spaceCriticalPercent: critPct.value,
      spaceQuotaMB: spaceQuotaMB.value,
      spaceMaxFileMB: spaceMaxFileMB.value,
      spaceRetentionDays: spaceRetentionDays.value,
    }
    if (token.value.trim()) patch.token = token.value.trim()
    await settingsUpdate(patch)
    toast('设置已保存(口令修改立即生效)', 'ok')
    token.value = ''
    info.value = await settingsInfo()
    spaceState.value = await getSpaceStatus().catch(() => null)
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    saving.value = false
  }
}

async function addWol() {
  const name = wolName.value.trim()
  const mac = wolMac.value.trim()
  if (!name || !mac) return
  try {
    await wolAdd(name, mac)
    wolName.value = ''
    wolMac.value = ''
    hosts.value = (await wolList()).hosts
    toast('已添加主机', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '添加失败', 'err')
  }
}

async function delWol(h: WolHost) {
  try {
    await wolDelete(h.id)
    hosts.value = (await wolList()).hosts
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  }
}

async function wake(h: WolHost) {
  try {
    await wolSend(h.mac)
    toast(`已发送唤醒包到 ${h.name}`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '唤醒失败', 'err')
  }
}

async function cleanup() {
  if (!confirm('立即执行维护清理?(回收站按保留天数清理 + 转码缓存淘汰)')) return
  try {
    await maintenanceCleanup()
    toast('维护清理已完成', 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '执行失败', 'err')
  }
}

async function cleanupConversation() {
  if (spaceCleaning.value) return
  if (!confirm('永久删除当前账号的全部对话消息和附件?此操作不进入回收站,且无法撤销。')) return
  spaceCleaning.value = true
  try {
    const result = await cleanupSpace(true)
    spaceState.value = result.status
    app.spaceUnread = result.status.unread
    toast(`已删除 ${result.deletedMessages} 条消息,释放 ${fmtSize(result.freedBytes)}`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '清理对话空间失败', 'err')
  } finally {
    spaceCleaning.value = false
  }
}

function setSize(s: UiSize) {
  ui.setSize(s)
}
</script>

<template>
  <LnModal :model-value="open" title="系统设置" width="600px" @update:model-value="emit('update:open', $event)">
    <div class="set__tabs">
      <button
        v-for="t in TABS"
        :key="t"
        class="set__tab"
        :class="{ 'set__tab--on': tab === t }"
        type="button"
        @click="tab = t"
      >
        {{ t }}
      </button>
    </div>

    <!-- 常规 -->
    <div v-if="tab === '常规'" class="set__form">
      <div class="set__appearance">
        <div class="set__appearance-label">
          <span>界面大小</span>
          <span class="set__dim">只影响本机浏览器,立即生效</span>
        </div>
        <div class="set__seg">
          <button
            v-for="s in SIZE_META"
            :key="s.id"
            type="button"
            class="set__seg-btn"
            :class="{ 'set__seg-btn--on': ui.size === s.id }"
            @click="setSize(s.id)"
          >
            {{ s.label }}
          </button>
        </div>
      </div>
      <LnField label="服务器名称" hint="显示在标题栏、品牌区与扫码说明">
        <LnInput v-model="serverName" placeholder="例如:林知雨的NAS" />
      </LnField>
      <LnField v-if="!info?.multiUser" label="访问口令" hint="留空保持不变;修改后旧口令立即失效">
        <LnInput v-model="token" type="password" placeholder="不修改则留空" />
      </LnField>
      <div class="set__grid">
        <LnField label="闲置锁定(分钟)"><LnInput v-model.number="idleLock" /></LnField>
        <LnField label="回收站保留(天)"><LnInput v-model.number="trashDays" /></LnField>
        <LnField label="转码缓存上限(MB)"><LnInput v-model.number="cacheMB" /></LnField>
        <LnField label="索引对账间隔(秒)"><LnInput v-model.number="refreshSec" /></LnField>
        <LnField label="空间告警阈值(%)"><LnInput v-model.number="warnPct" /></LnField>
        <LnField label="空间危急阈值(%)"><LnInput v-model.number="critPct" /></LnField>
      </div>
      <div class="set__foot">
        <span class="set__dim">{{ dirty ? '有未保存的修改' : '与服务器一致' }}</span>
        <LnBtn variant="primary" size="sm" :loading="saving" :disabled="!dirty" @click="save">保存</LnBtn>
      </div>
    </div>

    <!-- WoL -->
    <div v-else-if="tab === '网络唤醒'" class="set__form">
      <div class="set__wol">
        <div v-for="h in hosts" :key="h.id" class="set__wol-row">
          <span class="set__wol-name">{{ h.name }}</span>
          <span class="set__wol-mac">{{ h.mac }}</span>
          <LnBtn variant="primary" size="sm" @click="wake(h)">唤醒</LnBtn>
          <LnBtn variant="danger" size="sm" icon="trash" @click="delWol(h)">删除</LnBtn>
        </div>
        <p v-if="hosts.length === 0" class="set__dim">还没有主机记录</p>
      </div>
      <div class="set__grid set__grid--add">
        <LnField label="名称"><LnInput v-model="wolName" placeholder="例如:台式机" /></LnField>
        <LnField label="MAC 地址"><LnInput v-model="wolMac" placeholder="aa:bb:cc:dd:ee:ff" @enter="addWol" /></LnField>
        <LnBtn variant="tonal" size="sm" icon="plus" @click="addWol">添加</LnBtn>
      </div>
    </div>

    <!-- 对话空间 -->
    <div v-else-if="tab === '对话空间'" class="set__form">
      <template v-if="spaceState">
        <div class="set__kv"><span>当前账号消息</span><span>{{ spaceState.messageCount.toLocaleString() }} 条</span></div>
        <div class="set__kv">
          <span>附件占用 / 配额</span>
          <span>{{ fmtSize(spaceState.attachmentBytes) }} / {{ fmtSize(spaceState.quotaBytes) }}</span>
        </div>
        <div class="set__kv"><span>本机未读</span><span>{{ spaceState.unread }}</span></div>
      </template>
      <p v-else class="set__dim">正在读取当前账号的对话占用…</p>
      <div class="set__grid">
        <LnField label="每账号附件配额(MB)" hint="包含已发送和待发送附件">
          <LnInput v-model.number="spaceQuotaMB" :disabled="!auth.isAdmin" />
        </LnField>
        <LnField label="单附件上限(MB)" hint="上传初始化与分块都会校验">
          <LnInput v-model.number="spaceMaxFileMB" :disabled="!auth.isAdmin" />
        </LnField>
        <LnField label="消息保留(天)" hint="0 表示不自动删除;到期消息与附件一并清理">
          <LnInput v-model.number="spaceRetentionDays" :disabled="!auth.isAdmin" />
        </LnField>
      </div>
      <p class="set__dim">保留期由服务端后台执行。手动清空只影响当前登录账号,不影响其他用户。</p>
      <div class="set__foot">
        <LnBtn v-if="!auth.isViewer" variant="danger" size="sm" icon="trash" :loading="spaceCleaning" @click="cleanupConversation">
          清空当前账号对话
        </LnBtn>
        <span v-else class="set__dim">只读账号不能清理对话</span>
        <LnBtn v-if="auth.isAdmin" variant="primary" size="sm" :loading="saving" :disabled="!dirty" @click="save">保存策略</LnBtn>
      </div>
    </div>

    <!-- 维护 -->
    <div v-else-if="tab === '维护'" class="set__form">
      <p class="set__dim">立即执行一次维护:按保留天数清理回收站、淘汰超出上限的转码缓存、清理过期保险箱会话。</p>
      <LnBtn variant="danger" size="sm" icon="trash" @click="cleanup">立即清理</LnBtn>
    </div>

    <!-- 系统信息 -->
    <div v-else-if="tab === '系统信息'" class="set__form">
      <template v-if="info">
        <div class="set__kv"><span>版本</span><span>{{ info.version }}</span></div>
        <div class="set__kv"><span>运行平台</span><span>{{ info.goos }}/{{ info.goarch }}</span></div>
        <div class="set__kv"><span>数据目录</span><span>{{ info.dataDir }}</span></div>
        <div class="set__kv"><span>保险箱目录</span><span>{{ info.vaultDir }}</span></div>
        <div class="set__kv"><span>服务端口</span><span>{{ info.port }}</span></div>
        <div class="set__kv"><span>ffmpeg</span><span>{{ info.ffmpeg ? '可用(转码已启用)' : '未安装(老格式无法转码)' }}</span></div>
        <div class="set__kv"><span>索引文件数</span><span>{{ info.index?.fileCount?.toLocaleString() ?? '—' }}</span></div>
        <div class="set__kv"><span>多用户模式</span><span>{{ info.multiUser ? `是(${info.userCount} 个用户)` : '否' }}</span></div>
        <div class="set__kv"><span>访问口令</span><span>{{ info.tokenSet ? '已设置' : '未设置(局域网开放)' }}</span></div>
      </template>
    </div>

    <!-- 用户管理 -->
    <div v-else-if="tab === '用户'" class="set__users">
      <UsersPanel />
    </div>
  </LnModal>
</template>

<style scoped>
.set__tabs { display: flex; gap: var(--sp-1); margin-bottom: var(--sp-3); flex-wrap: wrap; }
.set__tab {
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-pill);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.set__tab--on { background: var(--l-primary); color: var(--l-on-primary); }

.set__form { display: flex; flex-direction: column; gap: var(--sp-3); }
.set__appearance {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-3);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.set__appearance-label { display: flex; flex-direction: column; gap: 2px; font-size: var(--fs-sm); }
.set__seg {
  display: flex;
  padding: 3px;
  gap: 2px;
  border-radius: var(--radius-pill);
  background: var(--l-ink);
  border: 1px solid var(--l-outline);
}
.set__seg-btn {
  min-width: 60px;
  height: 32px;
  padding: 0 var(--sp-3);
  border-radius: var(--radius-pill);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
  transition: background var(--dur) var(--ease), color var(--dur) var(--ease);
}
.set__seg-btn--on { background: var(--l-primary); color: var(--l-on-primary); }
.set__grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: var(--sp-3);
  align-items: end;
}
.set__grid--add { grid-template-columns: 1fr 1.2fr auto; }
.set__foot { display: flex; align-items: center; justify-content: space-between; }
.set__dim { font-size: var(--fs-caption); color: var(--l-text-dim); }
.set__kv { display: flex; justify-content: space-between; gap: var(--sp-3); font-size: var(--fs-sm); }
.set__kv > span:first-child { color: var(--l-text-dim); flex: none; }
.set__kv > span:last-child { text-align: right; word-break: break-all; }

.set__wol { display: flex; flex-direction: column; gap: var(--sp-2); }
.set__wol-row { display: flex; align-items: center; gap: var(--sp-2); }
.set__wol-name { flex: 1; font-size: var(--fs-sm); }
.set__wol-mac { font-size: var(--fs-caption); color: var(--l-text-dim); font-family: monospace; }
.set__users { min-height: 300px; }
</style>
