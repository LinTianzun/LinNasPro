<script setup lang="ts">
// 手机连接:二维码 + 地址列表 + 热点兜底说明(热点能力在 Android 端,网页展示信息即可)。
import { onMounted, ref } from 'vue'
import LnCard from '@/components/ui/LnCard.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { pairInfo, type PairInfo } from '@/api/modules/admin'
import { withToken } from '@/api/client'
import { toast } from '@/stores/toast'

const info = ref<PairInfo | null>(null)
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    info.value = await pairInfo()
  } catch (e) {
    toast(e instanceof Error ? e.message : '读取配对信息失败', 'err')
  } finally {
    loading.value = false
  }
}
onMounted(() => void load())

const qrUrl = () => (info.value ? withToken('/api/pair/qr') : '')

async function copy(text: string) {
  try {
    await navigator.clipboard.writeText(text)
    toast('已复制', 'ok')
  } catch {
    toast('复制失败', 'err')
  }
}
</script>

<template>
  <div class="pair">
    <LnSpinner v-if="loading && !info" class="pair__loading" />
    <template v-else-if="info">
      <LnCard class="pair__card">
        <div class="pair__qr">
          <img :src="qrUrl()" alt="配对二维码" @error="($event.target as HTMLImageElement).style.display = 'none'">
        </div>
        <p class="pair__hint">用手机 App 扫码即可自动填入服务器地址与凭据</p>
      </LnCard>

      <LnCard class="pair__card">
        <h3 class="pair__title"><LnIcon name="smartphone" :size="16" />手动输入</h3>
        <div v-for="u in info.urls" :key="u" class="pair__url">
          <span>{{ u }}</span>
          <button class="pair__copy" type="button" title="复制" @click="copy(u)"><LnIcon name="copy" :size="14" /></button>
        </div>
        <p class="pair__meta">App 在同一 WiFi 下也可通过「局域网发现」自动找到本服务器(mDNS / UDP 52701)。</p>
      </LnCard>
    </template>
  </div>
</template>

<style scoped>
.pair { display: flex; flex-direction: column; gap: var(--sp-3); }
.pair__loading { align-self: center; margin: var(--sp-8) 0; }
.pair__card { display: flex; flex-direction: column; align-items: center; gap: var(--sp-3); padding: var(--sp-6); }
.pair__qr img { width: 200px; height: 200px; border-radius: var(--radius-md); background: #fff; padding: 8px; }
.pair__hint { font-size: var(--fs-sm); color: var(--l-text-dim); }
.pair__title { display: flex; align-items: center; gap: var(--sp-2); font-size: var(--fs-md); align-self: flex-start; }
.pair__card > .pair__url:first-of-type { margin-top: var(--sp-2); }
.pair__url {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  width: 100%;
  padding: var(--sp-2) var(--sp-3);
  background: var(--l-surface-high);
  border-radius: var(--radius-md);
  font-size: var(--fs-sm);
}
.pair__copy { color: var(--l-text-dim); display: inline-flex; padding: var(--sp-1); border-radius: var(--radius-sm); }
.pair__copy:hover { color: var(--l-text); background: var(--l-outline); }
.pair__meta { font-size: var(--fs-caption); color: var(--l-text-dim); align-self: flex-start; }
</style>
