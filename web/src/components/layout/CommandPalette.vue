<script setup lang="ts">
// 命令面板:顶栏搜索按钮与 Ctrl+K 唤起,一个入口搜「文件 + 设置项 + 动作」。
// 三类结果合并成一条平铺列表,方向键选择、Enter 执行、Esc 关闭。
// 文件走 /api/search(输入防抖),设置项走 settingsNav 的关键词,动作是常用跳转与操作。
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import { search as searchFiles, type IndexHit } from '@/api/modules/media'
import { indexRefresh } from '@/api/modules/storage'
import { visibleSettingsNav } from '@/features/settings/settingsNav'
import { useAuthStore } from '@/stores/auth'
import { useUiStore } from '@/stores/ui'
import { toast } from '@/stores/toast'
import { fmtSize } from '@/lib/format'

const props = defineProps<{ open: boolean }>()
const emit = defineEmits<{ 'update:open': [v: boolean] }>()

const router = useRouter()
const auth = useAuthStore()
const ui = useUiStore()

interface Cmd {
  id: string
  group: '文件' | '设置' | '动作' | '最近'
  label: string
  hint: string
  icon: string
  run: () => unknown
}

const query = ref('')
const active = ref(0)
const inputEl = ref<HTMLInputElement | null>(null)
const fileHits = ref<IndexHit[]>([])
const searching = ref(false)
let timer: number | null = null
let seq = 0

function close() {
  emit('update:open', false)
}

const ACTIONS: Cmd[] = [
  { id: 'act-overview', group: '动作', label: '前往总览', hint: '查看运行状态与存储摘要', icon: 'home', run: () => router.push('/overview') },
  { id: 'act-browse', group: '动作', label: '前往我的文件', hint: '浏览全部存储库', icon: 'folder', run: () => router.push('/browse') },
  { id: 'act-media', group: '动作', label: '前往媒体库', hint: '视频 / 图片 / 音乐', icon: 'film', run: () => router.push('/media') },
  { id: 'act-search', group: '动作', label: '打开全局搜索', hint: '完整搜索页与正文索引', icon: 'search', run: () => router.push('/search') },
  { id: 'act-storage', group: '动作', label: '前往存储空间', hint: '容量、健康与巡检', icon: 'drive', run: () => router.push('/storage') },
  { id: 'act-tasks', group: '动作', label: '前往任务中心', hint: '上传 / 下载任务', icon: 'refresh', run: () => router.push('/tasks') },
  { id: 'act-vault', group: '动作', label: '前往隐私保险箱', hint: '私密文件', icon: 'lock', run: () => router.push('/vault') },
  { id: 'act-pair', group: '动作', label: '前往手机连接', hint: '扫码配对设备', icon: 'smartphone', run: () => router.push('/pair') },
  { id: 'act-refresh-index', group: '动作', label: '刷新文件索引', hint: '立即提交索引刷新', icon: 'refresh', run: async () => { try { await indexRefresh(); toast('已提交索引刷新', 'ok'); close() } catch (e) { toast(e instanceof Error ? e.message : '刷新失败', 'err') } } },
  { id: 'act-lock', group: '动作', label: '锁定屏幕', hint: '需要口令解锁', icon: 'lock', run: () => { auth.lock(); close() } },
  { id: 'act-theme', group: '动作', label: '切换深浅主题', hint: '在深色与浅色间切换', icon: 'sun', run: () => { ui.setChoice(ui.resolved === 'blue' || ui.resolved === 'green' || ui.resolved === 'amber' || ui.resolved === 'rose' || ui.resolved === 'teal' ? 'cloud' : 'blue'); close() } },
]

const SETTING_CMDS: Cmd[] = visibleSettingsNav(auth.isAdmin).flatMap((g) =>
  g.items.map((it) => ({
    id: `set-${it.key}`,
    group: '设置' as const,
    label: it.label,
    hint: `${g.title} · ${it.desc}`,
    icon: it.icon,
    run: () => router.push({ path: '/settings', query: { section: it.key } }),
  })),
)

function fileCmd(hit: IndexHit): Cmd {
  const vpath = `${hit.libId}/${hit.path}`.replace(/\/+/g, '/')
  const dir = '/' + hit.path.split('/').filter(Boolean).slice(0, -1).join('/')
  return {
    id: `file-${hit.libId}-${hit.path}`,
    group: '文件',
    label: hit.name,
    hint: `${fmtSize(hit.size)} · ${hit.kind || '文件'}`,
    icon: hit.kind === 'dir' ? 'folder' : hit.kind === 'video' ? 'video' : hit.kind === 'image' ? 'image' : hit.kind === 'audio' ? 'music' : 'file',
    run: () => router.push({ path: '/browse', query: { lib: hit.libId, path: dir, select: vpath } }),
  }
}

const fileCmds = computed(() => fileHits.value.slice(0, 8).map(fileCmd))

const results = computed<Cmd[]>(() => {
  const q = query.value.trim().toLowerCase()
  if (!q) {
    return [
      ...ACTIONS.filter((c) => ['act-overview', 'act-browse', 'act-search', 'act-refresh-index'].includes(c.id)),
      ...SETTING_CMDS.slice(0, 4),
    ]
  }
  const local = [...SETTING_CMDS, ...ACTIONS].filter((c) =>
    [c.label, c.hint].some((f) => f.toLowerCase().includes(q)),
  )
  return [...local, ...fileCmds.value]
})

watch(results, () => { if (active.value >= results.value.length) active.value = 0 })

watch(() => props.open, async (v) => {
  if (!v) {
    if (timer !== null) window.clearTimeout(timer)
    seq++
    return
  }
  query.value = ''
  active.value = 0
  fileHits.value = []
  await nextTick()
  inputEl.value?.focus()
})

watch(query, (q) => {
  if (timer !== null) window.clearTimeout(timer)
  seq++
  const my = seq
  const text = q.trim()
  if (!text) { fileHits.value = []; searching.value = false; return }
  searching.value = true
  timer = window.setTimeout(async () => {
    try {
      const hits = await searchFiles(text, '', 'all', 30)
      if (my === seq) fileHits.value = hits
    } catch {
      if (my === seq) fileHits.value = []
    } finally {
      if (my === seq) searching.value = false
    }
  }, 220)
})

function onKeydown(e: KeyboardEvent) {
  if (!props.open) return
  if (e.key === 'Escape') { e.preventDefault(); close(); return }
  if (e.key === 'ArrowDown') {
    e.preventDefault()
    active.value = results.value.length ? (active.value + 1) % results.value.length : 0
  } else if (e.key === 'ArrowUp') {
    e.preventDefault()
    active.value = results.value.length ? (active.value - 1 + results.value.length) % results.value.length : 0
  } else if (e.key === 'Enter') {
    e.preventDefault()
    const cmd = results.value[active.value]
    if (cmd) { close(); void cmd.run() }
  }
}

onBeforeUnmount(() => { if (timer !== null) window.clearTimeout(timer) })
</script>

<template>
  <Teleport to="body">
    <Transition name="cmdp">
      <div v-if="open" class="cmdp__mask" @mousedown.self="close">
        <div class="cmdp" role="dialog" aria-modal="true" aria-label="命令面板" @keydown="onKeydown">
          <div class="cmdp__input-wrap">
            <LnIcon name="search" :size="18" />
            <input
              ref="inputEl"
              v-model="query"
              class="cmdp__input"
              type="text"
              placeholder="搜索文件、设置项或输入动作…"
              aria-label="搜索文件、设置项或动作"
              autocomplete="off"
            >
            <span v-if="searching" class="cmdp__spin" aria-hidden="true" />
            <kbd class="cmdp__esc">Esc</kbd>
          </div>

          <div class="cmdp__list" role="listbox">
            <template v-if="results.length">
              <div v-for="(c, i) in results" :key="c.id" class="cmdp__row-wrap">
                <p v-if="i === 0 || results[i - 1]!.group !== c.group" class="cmdp__group">{{ c.group }}</p>
                <button
                  class="cmdp__row"
                  :class="{ 'cmdp__row--on': i === active }"
                  type="button"
                  role="option"
                  :aria-selected="i === active"
                  @mouseenter="active = i"
                  @click="close(); void c.run()"
                >
                  <span class="cmdp__ic"><LnIcon :name="c.icon" :size="16" /></span>
                  <span class="cmdp__label">{{ c.label }}</span>
                  <span class="cmdp__hint">{{ c.hint }}</span>
                  <LnIcon v-if="i === active" name="next" :size="14" class="cmdp__enter" />
                </button>
              </div>
            </template>
            <div v-else class="cmdp__empty">
              <LnIcon name="search" :size="24" />
              <p>没有匹配的文件、设置项或动作</p>
              <span>换个关键词试试，或按「全局搜索」查看正文索引</span>
            </div>
          </div>

          <div class="cmdp__foot">
            <span><kbd>↑</kbd><kbd>↓</kbd> 选择</span>
            <span><kbd>Enter</kbd> 执行</span>
            <span><kbd>Esc</kbd> 关闭</span>
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.cmdp__mask {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 12vh var(--sp-4) var(--sp-4);
  background: rgb(0 0 0 / 38%);
}
.cmdp {
  width: min(620px, 100%);
  max-height: 72vh;
  display: flex;
  flex-direction: column;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  box-shadow: var(--sh-3);
  overflow: hidden;
}
.cmdp__input-wrap {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  padding: var(--sp-4);
  border-bottom: var(--stroke) solid var(--l-outline);
  color: var(--l-text-dim);
}
.cmdp__input {
  flex: 1;
  min-width: 0;
  border: none;
  outline: none;
  background: transparent;
  color: var(--l-text);
  font-size: var(--fs-md);
}
.cmdp__spin {
  width: 14px;
  height: 14px;
  flex: none;
  border: 2px solid var(--l-outline);
  border-top-color: var(--l-primary);
  border-radius: 50%;
  animation: cmdp-spin 0.7s linear infinite;
}
@keyframes cmdp-spin { to { transform: rotate(360deg); } }
.cmdp__esc {
  flex: none;
  padding: 1px 6px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.cmdp__list {
  flex: 1;
  min-height: 120px;
  overflow-y: auto;
  padding: var(--sp-2);
}
.cmdp__group {
  padding: var(--sp-2) var(--sp-3) var(--sp-1);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  letter-spacing: 0.04em;
}
.cmdp__row {
  display: flex;
  align-items: center;
  gap: var(--sp-3);
  width: 100%;
  min-height: var(--touch-target);
  padding: 0 var(--sp-3);
  border-radius: var(--radius-md);
  color: var(--l-text);
  text-align: left;
}
.cmdp__row--on {
  background: var(--l-primary);
  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
}
.cmdp__ic {
  flex: none;
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text-dim);
}
.cmdp__row--on .cmdp__ic { color: var(--l-primary); }
.cmdp__label {
  flex: none;
  max-width: 52%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-sm);
}
.cmdp__hint {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.cmdp__enter { flex: none; }
.cmdp__empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-8) var(--sp-4);
  color: var(--l-text-dim);
  text-align: center;
}
.cmdp__empty p { color: var(--l-text); font-size: var(--fs-sm); }
.cmdp__empty span { font-size: var(--fs-caption); }
.cmdp__foot {
  display: flex;
  gap: var(--sp-4);
  padding: var(--sp-2) var(--sp-4);
  border-top: var(--stroke) solid var(--l-outline);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.cmdp__foot kbd {
  display: inline-block;
  min-width: 18px;
  padding: 1px 4px;
  margin-right: 3px;
  border: var(--stroke) solid var(--l-outline);
  border-radius: 4px;
  background: var(--l-surface-high);
  text-align: center;
}
.cmdp-enter-active, .cmdp-leave-active { transition: opacity var(--dur) var(--ease); }
.cmdp-enter-from, .cmdp-leave-to { opacity: 0; }
.cmdp-enter-active .cmdp, .cmdp-leave-active .cmdp { transition: transform var(--dur) var(--ease-out-expo); }
.cmdp-enter-from .cmdp, .cmdp-leave-to .cmdp { transform: translateY(-12px); }
@media (prefers-reduced-motion: reduce) {
  .cmdp-enter-active, .cmdp-leave-active, .cmdp-enter-active .cmdp, .cmdp-leave-active .cmdp { transition: none; }
}
</style>
