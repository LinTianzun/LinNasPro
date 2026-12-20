<script setup lang="ts">
// 右侧「空间与落盘信息」抽屉：落盘目录 / 占用策略 / 近期文件 / 在线设备。
// 数据由父级从现有接口聚合后传入，本组件只做展示与复制/定位回调。
import LnIcon from '@/components/ui/LnIcon.vue'
import { fmtSize, fileIcon } from '@/lib/format'

export interface DrawerFile {
  name: string
  size: number
  created: number
  kind: string
}

export interface DrawerDevice {
  /** 设备 ID（去重用；旧数据可能缺失，此时回落到 name）。 */
  id?: string
  name: string
  platform: string
  online: boolean
  current?: boolean
}

withDefaults(defineProps<{
  open: boolean
  dropPath?: string
  archivedBytes?: number
  retentionDays?: number
  quotaBytes?: number
  files?: DrawerFile[]
  devices?: DrawerDevice[]
}>(), {
  dropPath: '/Storage/Chat/my_device/',
  archivedBytes: 0,
  retentionDays: 90,
  quotaBytes: 0,
  files: () => [],
  devices: () => [],
})

const emit = defineEmits<{
  close: []
  copy: [text: string]
  preview: [file: DrawerFile]
}>()
</script>

<template>
  <aside class="drawer" :class="{ 'drawer--open': open }" aria-label="空间与落盘信息">
    <div class="drawer__inner">
      <div class="drawer__title">
        <span>空间与落盘信息</span>
        <button class="drawer__x" type="button" title="收起" @click="emit('close')"><LnIcon name="x" :size="16" /></button>
      </div>

      <section class="drawer__sec">
        <h4>
          <span>附件自动落盘目录</span>
          <LnIcon name="copy" :size="14" class="drawer__cp" @click="emit('copy', dropPath)" />
        </h4>
        <div class="drawer__path" @click="emit('copy', dropPath)">{{ dropPath }}</div>
        <p class="drawer__hint">发送图片、文件或粘贴截图时自动归档到此目录，支持正文与标签检索。</p>
      </section>

      <section class="drawer__sec">
        <h4><span>本会话占用与清理策略</span></h4>
        <div class="drawer__kv"><span>已归档体积</span><strong>{{ fmtSize(archivedBytes) }}</strong></div>
        <div class="drawer__kv"><span>自动清理</span><span>保留 {{ retentionDays }} 天</span></div>
        <div class="drawer__bar"><i :style="{ width: `${quotaBytes > 0 ? Math.min(100, Math.round(archivedBytes / quotaBytes * 100)) : 0}%` }" /></div>
      </section>

      <section class="drawer__sec">
        <h4><span>本会话近期文件 ({{ files.length }})</span></h4>
        <div v-if="files.length === 0" class="drawer__empty">还没有文件</div>
        <div v-for="f in files" :key="f.name" class="drawer__file" role="button" tabindex="0" :title="f.name" @click="emit('preview', f)" @keydown.enter.stop.prevent="emit('preview', f)">
          <span class="drawer__fname"><LnIcon :name="fileIcon(f.name, false)" :size="14" /><span class="drawer__fname-tx">{{ f.name }}</span></span>
          <span class="drawer__dim">{{ fmtSize(f.size) }}</span>
        </div>
      </section>

      <section class="drawer__sec">
        <h4><span>在线互通设备</span></h4>
        <div v-for="d in devices" :key="d.id || d.name" class="drawer__file drawer__dev" :title="d.name">
          <span class="drawer__devname">
            <i class="drawer__dot" :class="{ on: d.online }"></i>
            <LnIcon :name="d.platform === 'android' ? 'smartphone' : 'monitor'" :size="14" /> {{ d.name }}
          </span>
          <span :class="d.current ? 'drawer__cur' : d.online ? 'drawer__on' : 'drawer__dim'">{{ d.current ? '当前设备' : (d.online ? '在线' : '离线') }}</span>
        </div>
      </section>
    </div>
  </aside>
</template>

<style scoped>
/* 抽屉宽度随屏幕伸缩：窄屏 252px，大屏最多 320px。 */
.drawer { --dw: clamp(252px, 21vw, 320px); width: 0; overflow: hidden; border-left: 0 solid var(--l-outline); background: var(--l-surface-high); transition: width 0.26s cubic-bezier(0.25, 0.8, 0.25, 1); display: flex; flex-direction: column; flex: none; }
.drawer--open { width: var(--dw); border-left-width: 1px; }
.drawer__inner { width: var(--dw); padding: 16px; display: flex; flex-direction: column; gap: 14px; height: 100%; overflow-y: auto; }
.drawer__title { font-weight: 500; font-size: var(--fs-md); display: flex; justify-content: space-between; align-items: center; }
.drawer__x { border: none; background: transparent; color: var(--l-text-dim); cursor: pointer; display: inline-flex; padding: 4px; border-radius: var(--radius-sm); }
.drawer__x:hover { background: var(--l-surface); color: var(--l-text); }
.drawer__sec { background: var(--l-surface); border: 1px solid var(--l-outline); border-radius: var(--radius-md); padding: 13px; }
.drawer__sec h4 { font-size: var(--fs-xs); color: var(--l-text-dim); margin-bottom: 9px; font-weight: 500; display: flex; justify-content: space-between; align-items: center; }
.drawer__cp { cursor: pointer; }
.drawer__cp:hover { color: var(--l-primary); }
.drawer__path { font-family: monospace; font-size: var(--fs-xs); background: var(--l-surface-high); padding: 7px 9px; border-radius: var(--radius-sm); color: var(--l-primary); word-break: break-all; margin-bottom: 8px; cursor: pointer; border: 1px solid var(--l-outline); }
.drawer__path:hover { border-color: var(--l-primary); }
.drawer__hint { font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.5; }
.drawer__kv { display: flex; justify-content: space-between; font-size: var(--fs-xs); margin-bottom: 6px; color: var(--l-text-dim); }
.drawer__kv strong { font-family: monospace; color: var(--l-text); }
.drawer__bar { height: 6px; background: var(--l-outline); border-radius: var(--radius-pill); overflow: hidden; }
.drawer__bar i { display: block; height: 100%; background: var(--l-primary); }
.drawer__file { display: flex; align-items: center; justify-content: space-between; padding: 7px 6px; border-bottom: 1px dashed var(--l-outline); font-size: var(--fs-xs); border-radius: var(--radius-sm); cursor: pointer; }
.drawer__file:hover { background: var(--l-surface-high); }
.drawer__file:last-child { border-bottom: none; }
.drawer__file > span:first-child { display: inline-flex; align-items: center; gap: 4px; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drawer__fname { flex: 1; min-width: 0; }
.drawer__fname-tx { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drawer__file > .drawer__dim { flex: none; margin-left: 8px; white-space: nowrap; }
.drawer__dim { color: var(--l-text-dim); }
.drawer__on { color: var(--l-success); font-weight: 500; }
.drawer__cur { color: var(--l-primary); font-weight: 600; }
.drawer__empty { font-size: var(--fs-caption); color: var(--l-text-dim); }
.drawer__devname { display: inline-flex; align-items: center; gap: 6px; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.drawer__dot { flex: none; width: 7px; height: 7px; border-radius: 50%; background: var(--l-outline); }
.drawer__dot.on { background: var(--l-success); }
</style>
