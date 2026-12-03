<script setup lang="ts">
// 系统设置弹窗:服务器名称 / 访问口令 / 安全与清理 / 告警阈值 / 网络唤醒 / 维护 / 系统信息。
// 用户管理(admin)在此内嵌为独立页签。
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import SettingsSection from './SettingsSection.vue'
import UsersPanel from './UsersPanel.vue'
import {
  settingsInfo, settingsUpdate, wolList, wolAdd, wolDelete, wolSend, maintenanceCleanup, devicesClear,
  type SettingsInfo, type WolHost,
} from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { useLocalTaskStore } from '@/stores/localTasks'
import { useAuthStore } from '@/stores/auth'
import { useAppStore } from '@/stores/app'
import { cleanupSpace, getSpaceStatus, type SpaceStatus } from '@/api/modules/space'
import {
  getBackupStatus, runBackup, verifyBackup,
  type BackupStatus, type BackupVerifyResult,
} from '@/api/modules/backup'
import { fmtDateTime, fmtInt, fmtSize } from '@/lib/format'
import { dupScan, indexRefresh, patrolStart } from '@/api/modules/storage'
import { SIZE_META, THEME_META, useUiStore, type UiSize } from '@/stores/ui'
import { askConfirm } from '@/lib/confirm'

// 面板既可嵌在弹窗(SettingsModal)里,也可作为 /settings 页面主体。
// 页面版由左侧分组导航驱动切页(SettingsView),面板自身不再渲染页签。
withDefaults(defineProps<{ open?: boolean }>(), { open: true })
const emit = defineEmits<{ (e: 'dirty', v: boolean): void; (e: 'saving', v: boolean): void }>()

const auth = useAuthStore()
const app = useAppStore()
const ui = useUiStore()
const TABS = ['常规', '外观', '网络唤醒', '对话空间', '异地备份', '维护', '系统信息', ...(auth.isAdmin ? (['用户'] as const) : [])]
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

const backupEnabled = ref(false)
const backupTarget = ref('')
const backupIntervalHours = ref(24)
const backupKeep = ref(7)
const backupPassword = ref('')
const clearBackupPassword = ref(false)
const backupState = ref<BackupStatus | null>(null)
const backupRunning = ref(false)
const localTasks = useLocalTaskStore()
const backupVerifying = ref(false)
const verifyReport = ref<BackupVerifyResult | null>(null)
let backupPoll: number | null = null
const backupHealthLabel = computed(() => {
  switch (backupState.value?.health) {
    case 'ok':
      return '正常'
    case 'stale':
      return '超过预期未成功'
    case 'failed':
      return '最近一次失败'
    case 'unconfigured':
      return '未设置目标目录'
    case 'disabled':
      return '未启用'
    default:
      return '等待首次运行'
  }
})

const hosts = ref<WolHost[]>([])
const wolName = ref('')
const wolMac = ref('')

async function loadSettings() {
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
    backupEnabled.value = s.backupEnabled ?? false
    backupTarget.value = s.backupTarget ?? ''
    backupIntervalHours.value = s.backupIntervalHours ?? 24
    backupKeep.value = s.backupKeep ?? 7
    backupPassword.value = ''
    clearBackupPassword.value = false
    verifyReport.value = null
    token.value = ''
    const [w, space, backup] = await Promise.all([
      wolList(),
      getSpaceStatus().catch(() => null),
      getBackupStatus().catch(() => null),
    ])
    hosts.value = w.hosts
    spaceState.value = space
    backupState.value = backup
    backupRunning.value = backup?.running ?? false
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取设置失败', 'err')
  }
}

onMounted(() => { void loadSettings() })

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
    backupEnabled.value !== (info.value.backupEnabled ?? false) ||
    backupTarget.value !== (info.value.backupTarget ?? '') ||
    backupIntervalHours.value !== (info.value.backupIntervalHours ?? 24) ||
    backupKeep.value !== (info.value.backupKeep ?? 7) ||
    backupPassword.value !== '' ||
    clearBackupPassword.value ||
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
      backupEnabled: backupEnabled.value,
      backupTarget: backupTarget.value.trim(),
      backupIntervalHours: backupIntervalHours.value,
      backupKeep: backupKeep.value,
    }
    if (token.value.trim()) patch.token = token.value.trim()
    if (backupPassword.value.trim()) patch.backupPassword = backupPassword.value.trim()
    if (clearBackupPassword.value) patch.clearBackupPassword = true
    await settingsUpdate(patch)
    toast('设置已保存(口令修改立即生效)', 'ok')
    token.value = ''
    backupPassword.value = ''
    clearBackupPassword.value = false
    info.value = await settingsInfo()
    spaceState.value = await getSpaceStatus().catch(() => null)
    backupState.value = await getBackupStatus().catch(() => null)
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存失败', 'err')
  } finally {
    saving.value = false
  }
}

/** 页面版(SettingsView)用左侧导航驱动:切页 + 滚到某个小节。 */
async function selectTab(name: string, anchor?: string) {
  if ((TABS as readonly string[]).includes(name)) tab.value = name as (typeof TABS)[number]
  await nextTick()
  if (!anchor) {
    document.querySelector('.settings-page__main')?.scrollIntoView({ block: 'start', behavior: 'smooth' })
    return
  }
  document.getElementById(`set-${anchor}`)?.scrollIntoView({ block: 'start', behavior: 'smooth' })
}

watch(dirty, (v) => emit('dirty', v), { immediate: true })
watch(saving, (v) => emit('saving', v), { immediate: true })

defineExpose({ selectTab, save, dirty, saving })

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

const maintBusy = ref<Record<string, boolean>>({})

/** 维护动作:每项独立执行,失败只影响自己。 */
const MAINT: { key: string; title: string; desc: string; action: string; icon: string; danger?: boolean; run: () => void }[] = [
  {
    key: 'cleanup',
    title: '立即清理',
    desc: '按保留天数清理回收站、淘汰超限的转码缓存、清理过期保险箱会话',
    action: '执行',
    icon: 'trash',
    danger: true,
    run: () => void runMaint('cleanup', () => maintenanceCleanup().then(() => undefined), '维护清理已完成'),
  },
  {
    key: 'index',
    title: '刷新索引',
    desc: '登记一次全量索引刷新任务,完成后搜索与统计同步更新',
    action: '刷新',
    icon: 'refresh',
    run: () => void runMaint('index', () => indexRefresh().then(() => undefined), '已提交索引刷新任务'),
  },
  {
    key: 'patrol-quick',
    title: '快速巡检',
    desc: '检查存储库目录结构、索引对账与权限异常,约 1 分钟',
    action: '巡检',
    icon: 'shield',
    run: () => void runMaint('patrol-quick', () => patrolStart('quick').then(() => undefined), '已启动快速巡检'),
  },
  {
    key: 'patrol-deep',
    title: '深度巡检',
    desc: '逐个存储库校验文件可见性与索引一致性,耗时较长,建议空闲时执行',
    action: '巡检',
    icon: 'shield',
    run: () => void runMaint('patrol-deep', () => patrolStart('deep').then(() => undefined), '已启动深度巡检'),
  },
  {
    key: 'dup',
    title: '重复文件扫描',
    desc: '按内容哈希找出重复文件并给出可释放空间,结果在「存储空间 · 重复文件」查看',
    action: '扫描',
    icon: 'copy',
    run: () => void runMaint('dup', () => dupScan().then(() => undefined), '已启动重复文件扫描'),
  },
  {
    key: 'devices',
    title: '清理设备记录',
    desc: '清空已记住的手机配对与设备列表,不影响账号',
    action: '清理',
    icon: 'smartphone',
    danger: true,
    run: async () => {
      if (!await askConfirm('确定清空记住的设备记录?已配对的手机需要重新扫码。')) return
      void runMaint('devices', () => devicesClear().then(() => undefined), '设备记录已清空')
    },
  },
]

async function runMaint(key: string, fn: () => Promise<unknown>, okMsg: string) {
  if (maintBusy.value[key]) return
  maintBusy.value = { ...maintBusy.value, [key]: true }
  try {
    await fn()
    toast(okMsg, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '执行失败', 'err')
  } finally {
    maintBusy.value = { ...maintBusy.value, [key]: false }
  }
}


async function cleanupConversation() {
  if (spaceCleaning.value) return
  if (!await askConfirm('永久删除当前账号的全部对话消息和附件?此操作不进入回收站,且无法撤销。')) return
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

function fmtTime(ts: number): string {
  if (!ts) return '—'
  return fmtDateTime(ts)
}

async function refreshBackupStatus() {
  try {
    backupState.value = await getBackupStatus()
    backupRunning.value = backupState.value.running
    // 存储备份是长任务:登记到任务中心汇总展示(启停仍在本弹窗)。
    if (backupRunning.value) {
      localTasks.upsert({ id: 'backup', kind: 'backup', title: '存储备份', detail: backupState.value.target || '' })
    } else {
      localTasks.remove('backup')
    }
  } catch {
    // 轮询失败时保留上次状态，下一次继续尝试。
  }
}

function stopBackupPoll() {
  if (backupPoll !== null) {
    window.clearInterval(backupPoll)
    backupPoll = null
  }
}

function startBackupPoll() {
  stopBackupPoll()
  let ticks = 0
  backupPoll = window.setInterval(async () => {
    ticks++
    await refreshBackupStatus()
    if (!backupRunning.value || ticks > 300) stopBackupPoll()
  }, 2000)
}

async function backupNow() {
  if (backupRunning.value) return
  try {
    await runBackup()
    backupRunning.value = true
    toast('已开始备份，完成后可在本页查看结果', 'ok')
    startBackupPoll()
  } catch (e) {
    toast(e instanceof Error ? e.message : '启动备份失败', 'err')
  }
}

async function verifyLatest() {
  if (backupVerifying.value) return
  backupVerifying.value = true
  verifyReport.value = null
  try {
    const report = await verifyBackup()
    verifyReport.value = report
    toast(report.ok ? `校验通过:${report.files} 个文件` : '校验发现问题，请查看明细', report.ok ? 'ok' : 'err')
  } catch (e) {
    toast(e instanceof Error ? e.message : '校验失败', 'err')
  } finally {
    backupVerifying.value = false
  }
}

function clearPassword() {
  clearBackupPassword.value = true
  backupPassword.value = ''
}

onUnmounted(() => {
  stopBackupPoll()
  // 关窗后没人再轮询,残留登记会变成永远「进行中」的假任务。
  localTasks.remove('backup')
})</script>

<template>
  <div class="set__panel">
  <!-- 外观 -->
  <div v-if="tab === '外观'" class="set__form">
    <SettingsSection
      id="set-appearance"
      title="主题"
      desc="与 Android 客户端同源(design/tokens.json → tokens.css / colors.xml);切换即时生效,只影响本机浏览器。"
    >
      <div class="set__themes">
        <button
          v-for="t in THEME_META"
          :key="t.id"
          type="button"
          class="set__theme"
          :class="{ 'set__theme--on': ui.choice === t.id }"
          @click="ui.setChoice(t.id)"
        >
          <span class="set__theme-sw" :style="{ background: `linear-gradient(120deg, ${t.swatch}, ${t.accent})` }" />
          <span class="set__theme-nm">{{ t.label }}</span>
          <span class="set__theme-tag">{{ t.dark ? '深色' : '浅色' }}</span>
          <LnIcon v-if="ui.choice === t.id" name="check" :size="14" class="set__theme-ck" />
        </button>
      </div>
      <div class="set__theme-sys">
        <span>跟随系统(深色自动切墨蓝 / 浅色自动切云白)</span>
        <button
          type="button"
          class="set__seg-btn"
          :class="{ 'set__seg-btn--on': ui.choice === 'system' }"
          @click="ui.setChoice('system')"
        >{{ ui.choice === 'system' ? '已启用' : '启用' }}</button>
      </div>
    </SettingsSection>

    <SettingsSection id="set-appearance-size" title="界面大小" desc="同时作用于字号、按钮与间距;只影响本机浏览器,不影响其他设备。">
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
    </SettingsSection>
  </div>

  <!-- 常规 -->
  <div v-else-if="tab === '常规'" class="set__form">
    <SettingsSection id="set-general" title="基础信息" desc="显示在标题栏、品牌区与扫码说明里;改名后各端刷新即可看到。">
      <LnField label="服务器名称" hint="例如「客厅的 NAS」">
        <LnInput v-model="serverName" placeholder="例如:林知雨的NAS" />
      </LnField>
    </SettingsSection>

    <SettingsSection id="set-security" title="账号与安全" desc="口令留空表示不修改;闲置锁定到达后需要重新登录。">
      <LnField v-if="!info?.multiUser" label="访问口令" hint="留空保持不变;修改后旧口令立即失效">
        <LnInput v-model="token" type="password" placeholder="不修改则留空" />
      </LnField>
      <div class="set__grid">
        <LnField label="闲置锁定(分钟)"><LnInput v-model.number="idleLock" /></LnField>
      </div>
    </SettingsSection>

    <SettingsSection id="set-notify" title="通知" desc="剩余空间低于阈值时,总览与存储空间页会用颜色提示。">
      <div class="set__grid">
        <LnField label="空间告警阈值(%)"><LnInput v-model.number="warnPct" /></LnField>
        <LnField label="空间危急阈值(%)"><LnInput v-model.number="critPct" /></LnField>
      </div>
    </SettingsSection>

    <SettingsSection id="set-index" title="存储库与索引" desc="服务端每隔该间隔核对一次索引与实际文件;调大更省 CPU,调小发现漏索引更快。">
      <div class="set__grid">
        <LnField label="索引对账间隔(秒)"><LnInput v-model.number="refreshSec" /></LnField>
      </div>
    </SettingsSection>

    <SettingsSection id="set-trash" title="回收站与清理" desc="超过保留天数的回收站内容会被后台清理;删除的文件在此之前都能恢复。">
      <div class="set__grid">
        <LnField label="回收站保留(天)"><LnInput v-model.number="trashDays" /></LnField>
      </div>
    </SettingsSection>

    <SettingsSection id="set-transcode" title="缩略图与转码" desc="转码缓存超出上限时按最久未用淘汰;删掉不影响原文件。">
      <div class="set__grid">
        <LnField label="转码缓存上限(MB)"><LnInput v-model.number="cacheMB" /></LnField>
      </div>
    </SettingsSection>

    <div class="set__foot">
      <span class="set__dim">{{ dirty ? '有未保存的修改' : '与服务器一致' }}</span>
      <LnBtn variant="primary" size="sm" :loading="saving" :disabled="!dirty" @click="save">保存</LnBtn>
    </div>
  </div>

  <!-- WoL -->
  <div v-else-if="tab === '网络唤醒'" class="set__form">
    <SettingsSection
      id="set-wol"
      title="Wake-on-LAN 主机"
      desc="记录 MAC 地址后可在局域网内远程开机;需要目标机主板与网卡已开启 WoL,且与本机处于同一广播域。"
    >
      <div class="set__wol">
        <div v-for="h in hosts" :key="h.id" class="set__wol-row">
          <span class="set__wol-name">{{ h.name }}</span>
          <span class="set__wol-mac">{{ h.mac }}</span>
          <LnBtn variant="primary" size="sm" @click="wake(h)">唤醒</LnBtn>
          <LnBtn variant="danger" size="sm" icon="trash" @click="delWol(h)">删除</LnBtn>
        </div>
        <p v-if="hosts.length === 0" class="set__dim">还没有主机记录,在下面添加一台即可。</p>
      </div>
      <div class="set__grid set__grid--add">
        <LnField label="名称"><LnInput v-model="wolName" placeholder="例如:台式机" /></LnField>
        <LnField label="MAC 地址"><LnInput v-model="wolMac" placeholder="aa:bb:cc:dd:ee:ff" @enter="addWol" /></LnField>
        <LnBtn variant="tonal" size="sm" icon="plus" @click="addWol">添加</LnBtn>
      </div>
    </SettingsSection>
  </div>

  <!-- 对话空间 -->
  <div v-else-if="tab === '对话空间'" class="set__form">
    <SettingsSection id="set-space" title="当前账号占用" desc="只统计当前登录账号的对话数据;附件包含已发送与待发送。">
      <template v-if="spaceState">
        <div class="set__kv"><span>当前账号消息</span><span>{{ fmtInt(spaceState.messageCount) }} 条</span></div>
        <div class="set__kv">
          <span>附件占用 / 配额</span>
          <span>{{ fmtSize(spaceState.attachmentBytes) }} / {{ fmtSize(spaceState.quotaBytes) }}</span>
        </div>
        <div class="set__kv"><span>本机未读</span><span>{{ spaceState.unread }}</span></div>
      </template>
      <p v-else class="set__dim">正在读取当前账号的对话占用…</p>
    </SettingsSection>

    <SettingsSection id="set-space-policy" title="配额与保留期" desc="保留期由服务端后台执行;到期消息与附件一并清理,不会影响其他账号。">
      <div class="set__grid">
        <LnField label="每账号附件配额(MB)" hint="包含已发送和待发送附件">
          <LnInput v-model.number="spaceQuotaMB" :disabled="!auth.isAdmin" />
        </LnField>
        <LnField label="单附件上限(MB)" hint="上传初始化与分块都会校验">
          <LnInput v-model.number="spaceMaxFileMB" :disabled="!auth.isAdmin" />
        </LnField>
        <LnField label="消息保留(天)" hint="0 表示不自动删除">
          <LnInput v-model.number="spaceRetentionDays" :disabled="!auth.isAdmin" />
        </LnField>
      </div>
      <div class="set__foot">
        <span class="set__dim">只读账号不能修改配额</span>
        <LnBtn v-if="auth.isAdmin" variant="primary" size="sm" :loading="saving" :disabled="!dirty" @click="save">保存策略</LnBtn>
      </div>
    </SettingsSection>

    <SettingsSection
      id="set-space-danger"
      title="清空当前账号对话"
      desc="会删除当前账号的全部消息与附件,不可恢复;其他账号不受影响。"
      danger
    >
      <div class="set__foot">
        <span class="set__dim">删除前会再确认一次</span>
        <LnBtn
          v-if="!auth.isViewer"
          variant="danger"
          size="sm"
          icon="trash"
          :loading="spaceCleaning"
          data-testid="space-cleanup"
          @click="cleanupConversation"
        >
          清空当前账号对话
        </LnBtn>
        <span v-else class="set__dim">只读账号不能清理对话</span>
      </div>
    </SettingsSection>
  </div>

  <!-- 异地备份 -->
  <div v-else-if="tab === '异地备份'" class="set__form">
    <SettingsSection
      id="set-backup"
      title="定时备份"
      desc="只备份应用状态(配置、索引、用户、分享、日志);媒体与保险箱实际文件需另行备份。"
    >
      <label class="set__check">
        <input
          v-model="backupEnabled"
          type="checkbox"
          role="switch"
          :aria-checked="backupEnabled"
          :disabled="!auth.isAdmin"
          data-testid="backup-enabled"
        />
        <span>启用定时自动备份</span>
      </label>
      <LnField label="备份目标目录" hint="本机绝对路径或 UNC 共享,建议放在与数据盘不同的物理磁盘">
        <LnInput v-model="backupTarget" :disabled="!auth.isAdmin" placeholder="D:\LinNasPro-backups" />
      </LnField>
      <div class="set__grid">
        <LnField label="间隔(小时)" hint="1–168">
          <LnInput v-model.number="backupIntervalHours" :disabled="!auth.isAdmin" />
        </LnField>
        <LnField label="保留份数" hint="1–60,超出后删除最旧归档">
          <LnInput v-model.number="backupKeep" :disabled="!auth.isAdmin" />
        </LnField>
      </div>
      <LnField
        :label="backupState?.hasPassword ? '更换加密口令' : '加密口令(可留空)'"
        hint="AES-256-GCM;留空表示不加密。修改口令不会改变已有归档的加密方式"
      >
        <LnInput v-model="backupPassword" type="password" :disabled="!auth.isAdmin" placeholder="留空保持不变" />
      </LnField>
      <div class="set__foot">
        <span class="set__dim">{{ dirty ? '有未保存的修改' : '与服务器一致;保存后生效' }}</span>
        <LnBtn v-if="auth.isAdmin" variant="primary" size="sm" :loading="saving" :disabled="!dirty" @click="save">保存策略</LnBtn>
      </div>
    </SettingsSection>

    <SettingsSection
      v-if="backupState?.hasPassword && auth.isAdmin"
      id="set-backup-danger"
      title="清除备份口令"
      desc="清除后新归档不再加密(已有归档仍是加密的);忘记口令将无法恢复旧归档。"
      danger
    >
      <div class="set__foot">
        <span class="set__dim">当前归档使用口令加密</span>
        <LnBtn variant="danger" size="sm" data-testid="backup-clear-password" @click="clearPassword">
          清除口令(后续归档不加密)
        </LnBtn>
      </div>
    </SettingsSection>

    <SettingsSection id="set-backup-status" title="最近备份与恢复演练">
      <template v-if="backupState">
        <div class="set__kv">
          <span>最近备份</span>
          <span>
            {{ backupState.lastRun ? `${fmtTime(backupState.lastRun.finishedAt)} · ${backupState.lastRun.ok ? '成功' : '失败'}` : '尚未运行' }}
          </span>
        </div>
        <div v-if="backupState.lastRun && !backupState.lastRun.ok" class="set__kv">
          <span>失败原因</span><span>{{ backupState.lastRun.error }}</span>
        </div>
        <div class="set__kv">
          <span>健康状态</span>
          <span :class="{ 'set__bad': backupState.health === 'failed' || backupState.health === 'stale' || backupState.health === 'unconfigured' }">
            {{ backupHealthLabel }}
          </span>
        </div>
        <div class="set__kv">
          <span>最近成功</span>
          <span>{{ backupState.lastSuccessAt ? fmtTime(backupState.lastSuccessAt) : '尚无成功记录' }}</span>
        </div>
        <div class="set__kv">
          <span>归档 / 占用</span>
          <span>{{ backupState.archiveCount }} 份 / {{ fmtSize(backupState.archiveBytes) }}</span>
        </div>
        <div class="set__kv">
          <span>下次计划</span>
          <span>{{ backupState.nextRunAt ? fmtTime(backupState.nextRunAt) : (backupState.enabled ? '等待首次调度' : '未启用') }}</span>
        </div>
      </template>
      <p v-else class="set__dim">正在读取备份状态…</p>

      <div v-if="verifyReport" class="set__report">
        <div class="set__kv"><span>恢复演练</span><span>{{ verifyReport.ok ? '通过' : '发现问题' }}</span></div>
        <div class="set__kv"><span>归档</span><span>{{ verifyReport.file }}</span></div>
        <div class="set__kv">
          <span>文件 / 大小</span>
          <span>{{ verifyReport.files }} 个 / {{ fmtSize(verifyReport.bytes) }}</span>
        </div>
        <ul v-if="verifyReport.mismatches.length" class="set__mismatch">
          <li v-for="m in verifyReport.mismatches" :key="m">{{ m }}</li>
        </ul>
      </div>

      <div class="set__foot">
        <span class="set__dim">{{ backupRunning ? '备份进行中…' : '恢复演练只解密校验,不覆盖当前数据' }}</span>
        <LnBtn
          v-if="auth.isAdmin"
          variant="tonal"
          size="sm"
          :loading="backupVerifying"
          :disabled="!backupState || backupState.archiveCount === 0"
          @click="verifyLatest"
        >
          恢复演练
        </LnBtn>
        <LnBtn
          v-if="auth.isAdmin"
          variant="primary"
          size="sm"
          :loading="backupRunning"
          :disabled="backupRunning || !backupTarget.trim()"
          @click="backupNow"
        >
          立即备份
        </LnBtn>
      </div>
    </SettingsSection>
  </div>

  <!-- 维护 -->
  <div v-else-if="tab === '维护'" class="set__form">
    <SettingsSection
      id="set-maintenance"
      title="维护动作"
      desc="只清理由系统产生或已过保留期的数据;标红动作执行前会先弹确认框。"
    >
      <div class="set__maint">
        <div v-for="m in MAINT" :key="m.key" class="set__maint-row">
          <div class="set__maint-main">
            <span class="set__maint-t">{{ m.title }}</span>
            <span class="set__maint-d">{{ m.desc }}</span>
          </div>
          <LnBtn
            :variant="m.danger ? 'danger' : 'tonal'"
            size="sm"
            :icon="m.icon"
            :loading="!!maintBusy[m.key]"
            :data-testid="`maint-${m.key}`"
            @click="m.run"
          >
            {{ m.action }}
          </LnBtn>
        </div>
      </div>
    </SettingsSection>
  </div>

  <!-- 系统信息 -->
  <div v-else-if="tab === '系统信息'" class="set__form">
    <SettingsSection id="set-system" title="运行信息" desc="只读信息;排查问题或反馈缺陷时请附上版本与数据目录。">
      <template v-if="info">
        <div class="set__kv"><span>版本</span><span>{{ info.version }}</span></div>
        <div class="set__kv"><span>运行平台</span><span>{{ info.goos }}/{{ info.goarch }}</span></div>
        <div class="set__kv"><span>数据目录</span><span>{{ info.dataDir }}</span></div>
        <div class="set__kv"><span>保险箱目录</span><span>{{ info.vaultDir }}</span></div>
        <div class="set__kv"><span>服务端口</span><span>{{ info.port }}</span></div>
        <div class="set__kv"><span>ffmpeg</span><span>{{ info.ffmpeg ? '可用(转码已启用)' : '未安装(老格式无法转码)' }}</span></div>
        <div class="set__kv"><span>索引文件数</span><span>{{ info.index?.fileCount == null ? '—' : fmtInt(info.index.fileCount) }}</span></div>
        <div class="set__kv"><span>多用户模式</span><span>{{ info.multiUser ? `是(${info.userCount} 个用户)` : '否' }}</span></div>
        <div class="set__kv"><span>访问口令</span><span>{{ info.tokenSet ? '已设置' : '未设置(局域网开放)' }}</span></div>
      </template>
      <p v-else class="set__dim">正在读取系统信息…</p>
    </SettingsSection>
  </div>

  <!-- 用户管理 -->
  <div v-else-if="tab === '用户'" class="set__users">
    <UsersPanel />
  </div>
  </div>
</template>

<style scoped>
.set__themes {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: var(--sp-2);
}
.set__theme {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px;
  border-radius: var(--radius-md);
  border: var(--stroke) solid var(--l-outline);
  background: var(--l-surface);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease);
}
.set__theme:hover { border-color: var(--l-primary); }
.set__theme--on {
  border-color: var(--l-primary);
  box-shadow: 0 0 0 3px rgb(40 91 200 / 0.16);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--l-primary) 16%, transparent);
}
.set__theme-sw {
  display: block;
  height: 34px;
  border-radius: var(--radius-sm);
}
.set__theme-nm { font-size: var(--fs-caption); font-weight: 600; color: var(--l-text); }
.set__theme-tag { font-size: var(--fs-xs); color: var(--l-text-dim); }
.set__theme-ck { position: absolute; top: 8px; right: 8px; color: var(--l-primary); }
.set__theme-sys {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-2) var(--sp-3);
  border-radius: var(--radius-md);
  border: var(--stroke) dashed var(--l-outline);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.set__theme-sys .set__seg-btn { padding: 4px 10px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); background: var(--l-surface); font-size: var(--fs-caption); cursor: pointer; }
.set__theme-sys .set__seg-btn--on { background: var(--l-primary); border-color: var(--l-primary); color: var(--l-on-primary); }
@media (max-width: 900px) {
  .set__themes { grid-template-columns: repeat(3, minmax(0, 1fr)); }
}
.set__group {
  margin: var(--sp-1) 0 0;
  font-size: var(--fs-caption);
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--l-text-dim);
}
.set__maint { display: flex; flex-direction: column; gap: var(--sp-2); }
.set__maint-row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
}
.set__maint-main { display: flex; flex-direction: column; gap: 2px; min-width: 0; flex: 1; }
.set__maint-t { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.set__maint-d { font-size: var(--fs-xs); color: var(--l-text-dim); line-height: 1.55; }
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

.set__check {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-sm);
  flex-wrap: wrap;
}
.set__check input { width: 16px; height: 16px; accent-color: var(--l-primary); }
.set__report {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  padding: var(--sp-3);
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
}
.set__bad { color: var(--l-danger, #e5534b); }
.set__mismatch {
  margin: 0;
  padding-left: var(--sp-4);
  font-size: var(--fs-caption);
  color: var(--l-danger, #e5534b);
  word-break: break-all;
}
</style>
