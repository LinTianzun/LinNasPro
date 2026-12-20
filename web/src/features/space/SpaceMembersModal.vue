<script setup lang="ts">
// 对话空间:成员与在线设备弹窗。成员来自当前会话元信息,设备来自 /api/space/peers,
// 两者按 key / deviceId 关联以展示在线状态;底部展示当前会话的附件落盘目录。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import type { SpaceConversationMember } from '@/api/modules/space'
import type { DrawerDevice } from './SpaceContextDrawer.vue'

const props = withDefaults(defineProps<{
  open: boolean
  title: string
  members?: SpaceConversationMember[]
  devices?: DrawerDevice[]
  dropPath?: string
}>(), { members: () => [], devices: () => [], dropPath: '' })

const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const TONES = [
  'linear-gradient(135deg, var(--l-primary), color-mix(in srgb, var(--l-primary) 55%, #7c3aed))',
  'linear-gradient(135deg, var(--l-success), color-mix(in srgb, var(--l-success) 55%, #0ea5e9))',
  'linear-gradient(135deg, var(--l-amber), color-mix(in srgb, var(--l-amber) 55%, #f97316))',
]
function tone(key: string): string {
  let h = 0
  for (const ch of key || '') h = (h * 31 + ch.charCodeAt(0)) % 9973
  return TONES[h % TONES.length]
}

/** 成员行:自己的设备会话不展示成员,单聊/群聊按 member key 展示,在线状态取同名设备。 */
const rows = computed(() => props.members.map((m) => {
  const dev = props.devices.find((d) => d.id === m.key || d.name === m.name)
  return {
    key: m.key,
    name: m.name || m.key,
    initial: (m.name || m.key || '成').slice(0, 1),
    sub: m.isMe ? '我 · 当前账号' : '会话成员',
    known: !!dev,
    online: dev?.online ?? false,
    device: dev?.name || '',
    tone: tone(m.key),
  }
}))
const onlineDevices = computed(() => props.devices.filter((d) => d.online))
</script>

<template>
  <LnModal :model-value="open" :title="`${title} · 成员与在线设备`" width="480px" @update:model-value="emit('update:open', $event)">
    <div class="mem">
      <p class="mem__sub">成员信息来自会话，设备状态实时取自服务端心跳。</p>
      <section v-if="rows.length" class="mem__sec">
        <h4 class="mem__hd">会话成员 <span>{{ rows.length }}</span></h4>
        <div v-for="r in rows" :key="r.key" class="mem__row">
          <span class="mem__av" :style="{ background: r.tone }">{{ r.initial }}</span>
          <span class="mem__main">
            <b>{{ r.name }}</b>
            <small>{{ r.device ? `${r.sub} · ${r.device}` : r.sub }}</small>
          </span>
          <span class="mem__state" :class="{ on: r.known && r.online }"><i v-if="r.known"></i>{{ r.known ? (r.online ? '在线' : '离线') : '成员' }}</span>
        </div>
      </section>
      <section class="mem__sec">
        <h4 class="mem__hd">在线互通设备 <span>{{ onlineDevices.length }}/{{ devices.length }}</span></h4>
        <LnIcon v-if="devices.length === 0" name="monitor" :size="20" class="mem__empty" />
        <div v-for="d in devices" :key="d.id" class="mem__row">
          <span class="mem__dev">
            <LnIcon :name="d.platform === 'android' ? 'smartphone' : 'monitor'" :size="16" />
          </span>
          <span class="mem__main">
            <b>{{ d.name }}</b>
            <small>{{ d.platform === 'android' ? 'Android 手机' : 'PC / Web' }}{{ d.current ? ' · 当前设备' : '' }}</small>
          </span>
          <span class="mem__state" :class="{ on: d.online }"><i></i>{{ d.online ? '在线' : '离线' }}</span>
        </div>
      </section>
      <p class="mem__path"><LnIcon name="drive" :size="14" /> 落盘目录：<code>{{ dropPath || '/Storage/Chat/my_device/' }}</code></p>
    </div>
    <template #footer>
      <LnBtn variant="primary" @click="emit('update:open', false)">完成</LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.mem { display: flex; flex-direction: column; gap: var(--sp-3); }
.mem__sub { font-size: var(--fs-xs); color: var(--l-text-dim); }
.mem__sec { display: flex; flex-direction: column; gap: 4px; }
.mem__hd { font-size: var(--fs-xs); font-weight: 600; color: var(--l-text-dim); margin: 0 0 2px; }
.mem__hd span { font-weight: 400; }
.mem__row { display: flex; align-items: center; gap: 10px; padding: 7px 9px; border-radius: var(--radius-md); background: var(--l-surface-high); }
.mem__av { width: 32px; height: 32px; border-radius: var(--radius-sm); color: #fff; display: grid; place-items: center; font-size: var(--fs-sm); font-weight: 700; flex: none; }
.mem__dev { width: 32px; height: 32px; border-radius: var(--radius-sm); border: var(--stroke) solid var(--l-outline); display: grid; place-items: center; color: var(--l-primary); flex: none; }
.mem__main { display: flex; flex-direction: column; min-width: 0; flex: 1; }
.mem__main b { font-size: var(--fs-sm); font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mem__main small { font-size: var(--fs-caption); color: var(--l-text-dim); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mem__state { display: inline-flex; align-items: center; gap: 4px; flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.mem__state i { width: 7px; height: 7px; border-radius: 50%; background: var(--l-outline); }
.mem__state.on { color: var(--l-success); }
.mem__state.on i { background: var(--l-success); }
.mem__empty { color: var(--l-text-dim); }
.mem__path { display: flex; align-items: center; gap: 6px; font-size: var(--fs-xs); color: var(--l-text-dim); flex-wrap: wrap; }
.mem__path code { font-size: var(--fs-xs); color: var(--l-primary); }
</style>
