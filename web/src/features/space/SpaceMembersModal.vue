<script setup lang="ts">
// 对话空间:成员与在线设备弹窗。成员来自当前会话元信息,设备来自 /api/space/peers,
// 两者按 key / deviceId 关联以展示在线状态;底部展示当前会话的附件落盘目录。
import { computed } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import type { SpaceConversationMember, SpacePeerAccount, SpacePeerDevice } from '@/api/modules/space'
import type { DrawerDevice } from './SpaceContextDrawer.vue'

const props = withDefaults(defineProps<{
  open: boolean
  title: string
  members?: SpaceConversationMember[]
  /** /api/space/peers 的全部账号设备，用于识别其他账号成员的真实在线状态。 */
  accounts?: SpacePeerAccount[]
  devices?: DrawerDevice[]
  dropPath?: string
}>(), { members: () => [], accounts: () => [], devices: () => [], dropPath: '' })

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

/** 成员键可能是账号键 id:xxx，也可能是设备键 dev:id:xxx:deviceId。 */
function accountKeyOf(memberKey: string): string {
  const k = (memberKey || '').trim()
  if (!k.startsWith('dev:')) return k
  const rest = k.slice(4)
  const i = rest.lastIndexOf(':')
  return i >= 0 ? rest.slice(0, i) : rest
}
const accountMap = computed(() => new Map(props.accounts.map((a) => [a.key, a])))

interface DevRow extends SpacePeerDevice {
  /** 同名的多账号设备合并后展示归属账号,避免一行重复项堆叠。 */
  owners: string
}

/** 所有已知设备（peers 优先，旧服务端回落到抽屉传入的本账号设备）。
 *  同一台物理设备可能同时登记在多个账号下（同名同平台），弹窗按名称 + 平台合并展示。 */
const allDevices = computed<DevRow[]>(() => {
  const out: DevRow[] = []
  const seenId = new Set<string>()
  const pos = new Map<string, number>()
  const ownersOf = new Map<string, Set<string>>()
  const currentId = props.devices.find((d) => d.current)?.id || ''
  const add = (d: SpacePeerDevice, owner: string) => {
    const id = (d.id || d.name || '').trim()
    if (!id || seenId.has(id)) return
    seenId.add(id)
    const name = (d.name || d.id || '').trim()
    const key = `${name.toLowerCase()}|${platformOf(d)}`
    if (!ownersOf.has(key)) ownersOf.set(key, new Set())
    if (owner) ownersOf.get(key)!.add(owner)
    const at = pos.get(key)
    if (at !== undefined) {
      const prev = out[at]
      prev.online = prev.online || !!d.online || id === currentId
      prev.lastSeen = Math.max(prev.lastSeen || 0, d.lastSeen || 0)
      prev.owners = [...ownersOf.get(key)!].join('、')
      return
    }
    pos.set(key, out.length)
    out.push({
      id,
      name,
      platform: d.platform,
      lastSeen: d.lastSeen || 0,
      online: !!d.online || id === currentId,
      owners: [...ownersOf.get(key)!].join('、'),
    })
  }
  for (const a of props.accounts) {
    for (const d of a.devices ?? []) add(d, a.name || '')
  }
  for (const d of props.devices) {
    add({ id: d.id || '', name: d.name || '', platform: d.platform || '', lastSeen: 0, online: d.online }, '')
  }
  return out
})

const rows = computed(() => props.members.map((m) => {
  const account = accountMap.value.get(accountKeyOf(m.key))
  const devs = account?.devices ?? []
  const online = devs.some((d) => d.online)
  return {
    key: m.key,
    name: m.name || account?.name || m.key,
    initial: (m.name || account?.name || m.key || '成').slice(0, 1),
    avatar: account?.avatarUrl || '',
    sub: m.isMe ? '我 · 当前账号' : (devs.length ? `${devs.length} 台已登记设备` : '会话成员'),
    known: devs.length > 0,
    online,
    device: devs.filter((d) => d.online).map((d) => d.name).join('、'),
    tone: tone(m.key),
  }
}))
const onlineDevices = computed(() => allDevices.value.filter((d) => d.online))
const currentDeviceId = computed(() => props.devices.find((d) => d.current)?.id || '')
/** 平台标识大小写不敏感:服务端下发 "Android" / "PC",历史数据可能是空串或小写。 */
function platformOf(d: { platform?: string }): 'android' | 'ios' | 'pc' {
  const p = (d.platform || '').toLowerCase()
  if (p.includes('android')) return 'android'
  if (p.includes('ios') || p.includes('iphone') || p.includes('ipad')) return 'ios'
  return 'pc'
}
</script>

<template>
  <LnModal :model-value="open" :title="`${title} · 成员与在线设备`" width="480px" @update:model-value="emit('update:open', $event)">
    <div class="mem">
      <p class="mem__sub">成员信息来自会话，设备状态实时取自服务端心跳。</p>
      <section v-if="rows.length" class="mem__sec">
        <h4 class="mem__hd">会话成员 <span>{{ rows.length }}</span></h4>
        <div v-for="r in rows" :key="r.key" class="mem__row">
          <span class="mem__av" :style="{ background: r.tone }">
            <img v-if="r.avatar" class="mem__avimg" :src="r.avatar" :alt="r.name" loading="lazy" decoding="async" />
            <template v-else>{{ r.initial }}</template>
          </span>
          <span class="mem__main">
            <b>{{ r.name }}</b>
            <small>{{ r.device ? `${r.sub} · ${r.device}` : r.sub }}</small>
          </span>
          <span class="mem__state" :class="{ on: r.known && r.online }"><i v-if="r.known"></i>{{ r.known ? (r.online ? '在线' : '离线') : '成员' }}</span>
        </div>
      </section>
      <section class="mem__sec">
        <h4 class="mem__hd">在线互通设备 <span>{{ onlineDevices.length }}/{{ allDevices.length }}</span></h4>
        <LnIcon v-if="allDevices.length === 0" name="monitor" :size="20" class="mem__empty" />
        <div v-for="d in allDevices" :key="d.id" class="mem__row">
          <span class="mem__dev">
            <LnIcon :name="platformOf(d) === 'android' ? 'smartphone' : (platformOf(d) === 'ios' ? 'smartphone' : 'monitor')" :size="16" />
          </span>
          <span class="mem__main">
            <b>{{ d.name }}</b>
            <small>{{ platformOf(d) === 'android' ? 'Android 手机' : (platformOf(d) === 'ios' ? 'iOS 设备' : 'PC / Web') }}{{ d.owners ? ` · ${d.owners}` : '' }}{{ d.id === currentDeviceId ? ' · 当前设备' : '' }}</small>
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
.mem__av { width: 32px; height: 32px; border-radius: var(--radius-sm); color: #fff; display: grid; place-items: center; font-size: var(--fs-sm); font-weight: 700; flex: none; overflow: hidden; }
.mem__avimg { width: 100%; height: 100%; object-fit: cover; border-radius: inherit; }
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
