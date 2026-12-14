<script setup lang="ts">
// 保险箱「重复文件」扫描面板。数据全部来自服务端后台扫描(容器解密后按内容哈希比对),
// 前端只负责进度轮询、结果分组展示与动作派发。
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import { fmtSize } from '@/lib/format'
import { PollBackoff } from '@/lib/poll'
import { vaultDupScan, vaultDupStatus, type VaultDupStatus } from '@/api/modules/vault'

const props = defineProps<{
  vt: string
  open: boolean
  /** 嵌在详情栏里时用紧凑排版(标题栏交给外层按钮) */
  compact?: boolean
}>()

const emit = defineEmits<{
  close: []
  reveal: [path: string]
  /** 删除一组里多余的副本(保留第一个) */
  dedupe: [paths: string[]]
}>()

const st = ref<VaultDupStatus | null>(null)
const err = ref('')
const starting = ref(false)
let timer: number | undefined
const backoff = new PollBackoff(800, 3000, 30000)
let lastOk = true

const groups = computed(() => st.value?.groups ?? [])
const wasteTotal = computed(() => groups.value.reduce((n, g) => n + g.waste, 0))
const progress = computed(() => {
  const s = st.value
  if (!s || !s.total) return s?.running ? 0 : 100
  return Math.min(100, Math.round((s.scanned / s.total) * 100))
})

function stopPoll() {
  if (timer !== undefined) {
    window.clearTimeout(timer)
    timer = undefined
  }
}

/** 隐藏页降频、连续失败指数退避;成功一次立即恢复快节奏。 */
function schedulePoll() {
  stopPoll()
  timer = window.setTimeout(() => void refresh(), backoff.next(document.hidden, lastOk))
}

async function refresh() {
  try {
    st.value = await vaultDupStatus(props.vt)
    lastOk = true
    if (st.value.running) schedulePoll()
    else stopPoll()
  } catch (e: unknown) {
    lastOk = false
    err.value = e instanceof Error ? e.message : '读取扫描状态失败'
    schedulePoll()
  }
}

function onVisibilityChange() {
  if (timer !== undefined && st.value?.running) schedulePoll()
}
onMounted(() => document.addEventListener('visibilitychange', onVisibilityChange))

async function runScan() {
  err.value = ''
  starting.value = true
  try {
    await vaultDupScan(props.vt)
    await refresh()
  } catch (e: unknown) {
    err.value = e instanceof Error ? e.message : '启动扫描失败'
  } finally {
    starting.value = false
  }
}

watch(
  () => props.open,
  (o) => {
    if (o) {
      void refresh()
      // 没扫过(或上次失败)→ 直接开扫,省一次点击
      setTimeout(() => {
        if (st.value && !st.value.running && !st.value.done) void runScan()
      }, 120)
    } else stopPoll()
  },
)

onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', onVisibilityChange)
  stopPoll()
})

/** 组内保留第一份,其余为多余副本 */
function extras(g: { files: { path: string }[] }) {
  return g.files.slice(1).map((f) => f.path)
}
</script>

<template>
  <div v-if="open" class="vdup" :class="{ 'vdup--compact': compact }" data-testid="vault-dupes">
    <div v-if="!compact" class="vdup__hd">
      <span class="vdup__title">重复文件</span>
      <span class="vdup__sub">按内容比对(解密后算哈希),同大小才会真正比对</span>
      <LnBtn variant="ghost" size="sm" class="vdup__x" title="关闭" data-testid="vault-dupes-close" @click="emit('close')">×</LnBtn>
    </div>

    <p v-if="err" class="vdup__err">{{ err }}</p>

    <div v-if="st?.running" class="vdup__run" data-testid="vault-dupes-running">
      <div class="vdup__bar"><i :style="{ width: progress + '%' }" /></div>
      <div class="vdup__run-t">
        正在比对 {{ st.scanned }}/{{ st.total }}<template v-if="st.current"> · {{ st.current }}</template>
      </div>
    </div>

    <div v-else-if="st?.done && !groups.length" class="vdup__empty" data-testid="vault-dupes-empty">
      没有发现重复文件<template v-if="st">(共检查 {{ st.files }} 个文件)</template>
      <LnBtn size="sm" :disabled="starting" @click="runScan">重新扫描</LnBtn>
    </div>

    <template v-else-if="groups.length">
      <div class="vdup__sum" data-testid="vault-dupes-summary">
        <span>发现 <b>{{ groups.length }}</b> 组重复,可释放 <b>{{ fmtSize(wasteTotal) }}</b></span>
        <LnBtn size="sm" :disabled="starting || st?.running" @click="runScan">重新扫描</LnBtn>
      </div>
      <ul class="vdup__list">
        <li v-for="g in groups" :key="g.hash" class="vdup__g" :data-testid="'vault-dup-group'">
          <div class="vdup__g-hd">
            <span class="vdup__g-size">{{ fmtSize(g.size) }} × {{ g.files.length }}</span>
            <span class="vdup__g-waste">可释放 {{ fmtSize(g.waste) }}</span>
            <LnBtn size="sm" variant="danger" :data-testid="'vault-dup-dedupe'" @click="emit('dedupe', extras(g))">
              删除多余副本
            </LnBtn>
          </div>
          <ul class="vdup__files">
            <li v-for="(f, i) in g.files" :key="f.path" class="vdup__f">
              <span class="vdup__f-tag">{{ i === 0 ? '保留' : '副本' }}</span>
              <span class="vdup__f-name" :title="f.path">{{ f.name }}</span>
              <span class="vdup__f-path" :title="f.path">{{ f.path === f.name ? '保险箱根目录' : f.path }}</span>
              <LnBtn variant="ghost" size="sm" class="vdup__f-go" @click="emit('reveal', f.path)">打开位置</LnBtn>
            </li>
          </ul>
        </li>
      </ul>
    </template>

    <div v-else class="vdup__empty">
      <LnBtn size="sm" :disabled="starting" @click="runScan">开始扫描</LnBtn>
    </div>
  </div>
</template>

<style scoped>
.vdup {
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  padding: var(--sp-3);
  margin-bottom: var(--sp-3);
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
}
.vdup__hd {
  display: flex;
  align-items: baseline;
  gap: var(--sp-2);
}
.vdup__title {
  font-weight: 600;
  font-size: var(--fs-md);
}
.vdup__sub {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
}
.vdup__x {
  min-height: 0;
  margin-left: auto;
  border: 0;
  background: none;
  color: var(--l-text-dim);
  font-size: var(--fs-lg);
  line-height: 1;
  cursor: pointer;
}
.vdup__err {
  color: var(--l-danger);
  font-size: var(--fs-sm);
  margin: 0;
}
.vdup__bar {
  height: 6px;
  border-radius: 3px;
  background: var(--l-surface-high);
  overflow: hidden;
}
.vdup__bar i {
  display: block;
  height: 100%;
  background: var(--l-primary);
  transition: width 0.3s ease;
}
.vdup__run-t {
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  margin-top: 6px;
}
.vdup__empty {
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.vdup__sum {
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  display: flex;
  align-items: center;
  gap: var(--sp-2);
}
.vdup__sum b {
  color: var(--l-text);
}
.vdup__list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  max-height: 46vh;
  overflow: auto;
}
.vdup__g {
  border: 1px solid var(--l-outline);
  border-radius: var(--radius-sm);
  padding: var(--sp-2);
  background: var(--l-surface-high);
}
.vdup__g-hd {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin-bottom: 6px;
}
.vdup__g-size {
  font-weight: 600;
  font-size: var(--fs-sm);
}
.vdup__g-waste {
  color: var(--l-amber);
  font-size: var(--fs-xs);
}
.vdup__g-hd :deep(.ln-btn) {
  margin-left: auto;
}
.vdup__files {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.vdup__f {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  font-size: var(--fs-xs);
  padding: 2px 0;
  min-width: 0;
}
.vdup__f-tag {
  flex: none;
  color: var(--l-text-dim);
  border: 1px solid var(--l-outline);
  border-radius: 3px;
  padding: 0 4px;
}
.vdup__f-name {
  flex: none;
  color: var(--l-text);
  max-width: 40%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vdup__f-path {
  flex: 1 1 auto;
  min-width: 0;
  color: var(--l-text-dim);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vdup__f-go {
  min-height: 0;
  flex: none;
  border: 0;
  background: none;
  color: var(--l-primary);
  cursor: pointer;
  font-size: var(--fs-xs);
  padding: 0;
}

/* ---- 详情栏紧凑模式 ---- */
.vdup--compact {
  border: 0;
  border-radius: 0;
  margin-bottom: 0;
  gap: var(--sp-2);
  padding: var(--sp-2);
  max-height: 38vh;
  overflow: auto;
}
.vdup--compact .vdup__list { max-height: none; }
.vdup--compact .vdup__sum {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 4px;
  font-size: var(--fs-xs);
}
.vdup--compact .vdup__sum :deep(.ln-btn) { justify-self: start; }
.vdup--compact .vdup__g-hd {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: 2px 6px;
  margin-bottom: 4px;
}
.vdup--compact .vdup__g-hd :deep(.ln-btn) {
  grid-column: 1 / -1;
  justify-self: start;
  margin-left: 0;
}
.vdup--compact .vdup__g-size,
.vdup--compact .vdup__g-waste {
  white-space: nowrap;
  font-size: var(--fs-xs);
}
.vdup--compact .vdup__files { gap: 3px; }
.vdup--compact .vdup__f {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 1px 6px;
  align-items: baseline;
}
.vdup--compact .vdup__f-name {
  font-size: var(--fs-caption);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vdup--compact .vdup__f-path {
  grid-column: 2;
  font-size: var(--fs-micro);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.vdup--compact .vdup__f-go {
  grid-column: 2;
  justify-self: start;
  padding: 0;
  font-size: var(--fs-xs);
}
</style>
