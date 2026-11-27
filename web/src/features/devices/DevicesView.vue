<script setup lang="ts">
// 设备管理:访问过本服务的设备列表(IP/UA/首次/最近/次数),可清空。
import { onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import { devicesList, devicesClear, type DeviceItem } from '@/api/modules/admin'
import { toast } from '@/stores/toast'
import { fmtTime } from '@/lib/format'

const items = ref<DeviceItem[]>([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    items.value = await devicesList()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取设备失败', 'err')
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

function platform(ua: string): string {
  if (/Android/i.test(ua)) return 'Android'
  if (/iPhone|iPad|iOS/i.test(ua)) return 'iOS'
  if (/Windows/i.test(ua)) return 'Windows'
  if (/Macintosh/i.test(ua)) return 'macOS'
  if (/Linux/i.test(ua)) return 'Linux'
  return '未知'
}

async function clearAll() {
  if (!confirm('清空全部设备记录?(不影响已登录会话)')) return
  try {
    await devicesClear()
    toast('已清空设备记录', 'ok')
    await load()
  } catch (e) {
    toast(e instanceof Error ? e.message : '操作失败', 'err')
  }
}
</script>

<template>
  <div class="dv">
    <div class="dv__head">
      <span class="dv__dim">共 {{ items.length }} 台设备;记录来自访问过管理端的浏览器/客户端</span>
      <LnBtn variant="danger" size="sm" icon="trash" :disabled="items.length === 0" @click="clearAll">清空记录</LnBtn>
    </div>

    <LnSpinner v-if="loading" class="dv__loading" />
    <LnEmptyState v-else-if="items.length === 0" icon="monitor" title="还没有设备记录" hint="手机 App 或其他浏览器连接后会出现在这里" />

    <div v-else class="dv__list">
      <div v-for="(d, i) in items" :key="i" class="drow">
        <span class="drow__ic"><LnIcon :name="platform(d.UA) === 'Android' || platform(d.UA) === 'iOS' ? 'smartphone' : 'monitor'" :size="17" /></span>
        <span class="drow__main">
          <span class="drow__ip">{{ d.IP }} <span class="drow__pf">{{ platform(d.UA) }}</span></span>
          <span class="drow__ua" :title="d.UA">{{ d.UA }}</span>
        </span>
        <span class="drow__meta">首次 {{ fmtTime(d.First) }} · 最近 {{ fmtTime(d.Last) }} · {{ d.Count }} 次</span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.dv { display: flex; flex-direction: column; gap: var(--sp-3); }
.dv__head { display: flex; align-items: center; justify-content: space-between; gap: var(--sp-3); flex-wrap: wrap; }
.dv__dim { font-size: var(--fs-sm); color: var(--l-text-dim); }
.dv__loading { align-self: center; margin: var(--sp-8) 0; }
.dv__list { display: flex; flex-direction: column; gap: 2px; }
.drow {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  min-height: 52px;
  padding: var(--sp-1) var(--sp-3);
  border-radius: var(--radius-md);
}
.drow:hover { background: var(--l-surface-high); }
.drow__ic {
  width: 34px;
  height: 34px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  border-radius: 50%;
  background: var(--l-surface-high);
  color: var(--l-text-dim);
  flex: none;
}
.drow__main { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.drow__ip { font-size: var(--fs-md); display: flex; align-items: center; gap: var(--sp-2); }
.drow__pf {
  font-size: var(--fs-xs);
  color: var(--l-on-primary);
  background: var(--l-primary);
  border-radius: var(--radius-pill);
  padding: 0 8px;
}
.drow__ua { font-size: var(--fs-xs); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drow__meta { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
</style>
