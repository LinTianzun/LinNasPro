import { backupNow, backupStatus, backupVerify, type BackupStatus, type BackupVerifyResult } from '@/api/modules/admin'
import { fmtDateTime } from '@/lib/format'
import { toast } from '@/stores/toast'
import type { Ref } from 'vue'

export function useSettingsBackup(deps: {
  backupEnabled: Ref<boolean>
  backupTarget: Ref<string>
  backupIntervalHours: Ref<number>
  backupKeep: Ref<number>
  backupPassword: Ref<string>
  clearBackupPassword: Ref<boolean>
  backupState: Ref<BackupStatus | null>
  backupRunning: Ref<boolean>
  backupVerifying: Ref<boolean>
  verifyReport: Ref<BackupVerifyResult | null>
  backupPoll: Ref<number | null>
}) {
export function useSettingsBackup() {
async function refreshBackupStatus() {
  try {
    backupState.value = await getBackupStatus()
    backupRunning.value = backupState.value.running
    // 存储备份是长任务:登记到任务中心汇总展示(启停仍在本页)。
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
  if (backupPoll.value !== null) {
    window.clearInterval(backupPoll.value)
    backupPoll.value = null
  }
}

function startBackupPoll() {
  stopBackupPoll()
  let ticks = 0
  backupPoll.value = window.setInterval(async () => {
    if (document.hidden) return // 页面切走时暂停备份进度轮询,回来由 visibilitychange 补一次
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
})
</script>

<template>
  <div class="set__panel" :key="view">
    <!-- 基础信息 -->
    <div v-if="view === 'general'" class="set__form">
      <SettingsSection id="set-general" title="服务器名称" desc="显示在标题栏、品牌区与扫码说明里;改名后各端刷新即可看到。">
        <LnField label="服务器名称" hint="例如「客厅的 NAS」">
          <LnInput v-model="serverName" placeholder="例如:林知雨的NAS" />
        </LnField>
        <div class="set__preview">

  return {
    refreshBackupStatus, stopBackupPoll, startBackupPoll, backupNow, verifyLatest, clearPassword,
  }
}
