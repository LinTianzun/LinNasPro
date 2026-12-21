<script setup lang="ts">
// 「往合集里添加内容」:直接浏览存储库目录,勾选文件 / 文件夹后加入合集。
// 以前往合集里加东西必须先回到文件浏览、勾选、再走多选栏,路径太长。
import { computed, ref, watch } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnCheck from '@/components/ui/LnCheck.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { ls as lsApi, type LsEntry } from '@/api/modules/files'
import { overview } from '@/api/modules/storage'
import { fmtSize } from '@/lib/format'
import { toast } from '@/stores/toast'

const props = defineProps<{
  modelValue: boolean
  /** 已在合集里的路径,添加时会标灰,避免重复点选 */
  existing?: string[]
}>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'add', vpaths: string[]): void
}>()

interface Lib {
  id: string
  name: string
  readOnly?: boolean
  offline?: boolean
}

const libs = ref<Lib[]>([])
const libId = ref('')
const path = ref('')
interface Row extends LsEntry { _vpath: string; _added: boolean }
const entries = ref<Row[]>([])
const loading = ref(false)
const error = ref('')
const picked = ref<Set<string>>(new Set())
let seq = 0

const open = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})
const vpath = computed(() => (libId.value ? `/${libId.value}${path.value === '/' ? '' : path.value}` : ''))
const canGoUp = computed(() => path.value && path.value !== '/')
const pickedCount = computed(() => picked.value.size)

function reset() {
  picked.value = new Set()
  path.value = ''
  entries.value = []
  error.value = ''
}

async function loadLibs() {
  if (libs.value.length) return
  try {
    const o = await overview()
    libs.value = (o.libs || []).map((l) => ({ id: l.id, name: l.name, readOnly: l.readOnly, offline: l.offline }))
  } catch {
    error.value = '存储库列表读取失败'
  }
}

async function load(p: string) {
  if (!libId.value) return
  const mine = ++seq
  loading.value = true
  error.value = ''
  try {
    const base = `/${libId.value}`
    const full = p === '/' ? base : `${base}${p}`
    const r = await lsApi(full)
    if (mine !== seq) return
    path.value = r.path.replace(base, '') || '/'
    const existingSet = new Set(props.existing || [])
    const root = r.path.replace(/\/$/, '')
    entries.value = (r.entries || []).map((e) => ({
      ...e,
      _vpath: `${root}/${e.name}`,
      _added: existingSet.has(`${root}/${e.name}`),
    }))
  } catch (e) {
    if (mine === seq) error.value = e instanceof Error ? e.message : '目录读取失败'
  } finally {
    if (mine === seq) loading.value = false
  }
}

function pickLib(l: Lib) {
  if (l.offline) {
    toast('这个存储库当前离线', 'err')
    return
  }
  libId.value = l.id
  reset()
  void load('/')
}

function toggle(e: Row) {
  const p = e._vpath
  if (e._added) return
  if (picked.value.has(p)) picked.value.delete(p)
  else picked.value.add(p)
  // Set 的响应式:整体替换以触发重新渲染
  picked.value = new Set(picked.value)
}

function enter(e: Row) {
  const base = `/${libId.value}`
  void load(e._vpath.replace(base, ''))
}

function goUp() {
  const idx = path.value.lastIndexOf('/')
  void load(idx > 0 ? path.value.slice(0, idx) : '/')
}

function confirm() {
  if (!pickedCount.value) return
  emit('add', Array.from(picked.value))
  open.value = false
}

// 打开时先等存储库列表回来,再自动选中第一个——否则首次打开会因为 libs 还是空数组而不加载目录。
watch(open, async (v) => {
  if (!v) return
  reset()
  await loadLibs()
  if (!libId.value && libs.value.length) pickLib(libs.value[0]!)
})
</script>

<template>
  <LnModal v-model="open" title="往合集里添加内容" width="720px">
    <div class="cadd">
      <aside class="cadd__libs">
        <p class="cadd__lbl">存储库</p>
        <button
          v-for="l in libs"
          :key="l.id"
          type="button"
          class="cadd__lib"
          :class="{ 'cadd__lib--on': l.id === libId }"
          :disabled="l.offline"
          @click="pickLib(l)"
        >
          <LnIcon name="folder" :size="15" />
          <span class="cadd__lib-nm">{{ l.name }}</span>
          <span v-if="l.readOnly" class="cadd__tag">只读</span>
          <span v-if="l.offline" class="cadd__tag">离线</span>
        </button>
      </aside>

      <section class="cadd__browse">
        <div class="cadd__path">
          <button type="button" class="cadd__up" :disabled="!canGoUp" title="上一级" @click="goUp">
            <LnIcon name="chevron-left" :size="15" />
          </button>
          <code class="cadd__vpath">{{ vpath || '—' }}</code>
        </div>

        <LnSpinner v-if="loading" class="cadd__spin" />
        <div v-else-if="error" class="cadd__err">{{ error }}</div>
        <div v-else-if="!entries.length" class="cadd__empty">这个目录是空的</div>
        <ul v-else class="cadd__list">
          <li v-for="e in entries" :key="e._vpath" class="cadd__row" :class="{ 'cadd__row--added': e._added }">
            <LnCheck
              class="cadd__check"
              :checked="picked.has(e._vpath) || e._added"
              :disabled="e._added"
              :title="e._added ? '已在合集中' : (picked.has(e._vpath) ? '取消选择' : '选择')"
              @change="toggle(e)"
            />
            <button v-if="e.isDir" type="button" class="cadd__open" :title="`进入 ${e.name}`" @click="enter(e)">
              <LnIcon name="folder" :size="16" />
              <span class="cadd__nm">{{ e.name }}</span>
            </button>
            <span v-else class="cadd__file" role="button" tabindex="0" @click="toggle(e)" @keydown.enter.prevent="toggle(e)">
              <LnIcon name="file" :size="16" />
              <span class="cadd__nm">{{ e.name }}</span>
              <span class="cadd__size">{{ fmtSize(e.size) }}</span>
            </span>
            <span v-if="e._added" class="cadd__tag">已在合集</span>
          </li>
        </ul>
      </section>
    </div>

    <template #footer>
      <span class="cadd__count">已选 {{ pickedCount }} 项</span>
      <LnBtn variant="ghost" @click="open = false">取消</LnBtn>
      <LnBtn variant="primary" :disabled="!pickedCount" data-testid="combo-add-ok" @click="confirm">
        加入合集
      </LnBtn>
    </template>
  </LnModal>
</template>

<style scoped>
.cadd { display: grid; grid-template-columns: 168px minmax(0, 1fr); gap: var(--sp-3); min-height: 320px; }
.cadd__lbl { margin: 0 0 6px; font-size: var(--fs-xs); color: var(--l-text-dim); }
.cadd__libs { display: flex; flex-direction: column; gap: 2px; border-right: var(--stroke) solid var(--l-outline); padding-right: var(--sp-3); }
.cadd__lib {
  display: flex; align-items: center; gap: 8px; min-width: 0;
  padding: 8px 10px; border-radius: var(--radius-sm); border: 0; background: transparent;
  color: var(--l-text); font-size: var(--fs-sm); text-align: left; cursor: pointer;
}
.cadd__lib:hover { background: var(--l-surface-high); }
.cadd__lib--on { background: var(--l-primary); color: #fff; }
.cadd__lib--on .cadd__lib-nm { color: #fff; }
.cadd__lib-nm { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cadd__tag { flex: none; font-size: var(--fs-xs); padding: 1px 5px; border-radius: 5px; background: rgb(0 0 0 / 6%); color: var(--l-text-dim); }
.cadd__lib--on .cadd__tag { background: rgb(255 255 255 / 22%); color: #fff; }
.cadd__browse { display: flex; flex-direction: column; min-width: 0; }
.cadd__path { display: flex; align-items: center; gap: 8px; min-width: 0; }
.cadd__up {
  flex: none; width: 30px; height: 30px; display: grid; place-items: center;
  border: var(--stroke) solid var(--l-outline); border-radius: var(--radius-sm); background: var(--l-surface);
  color: var(--l-text); cursor: pointer;
}
.cadd__up:disabled { opacity: .45; cursor: default; }
.cadd__vpath { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: var(--fs-xs); color: var(--l-text-dim); }
.cadd__list { list-style: none; margin: var(--sp-2) 0 0; padding: 0; overflow: auto; max-height: 300px; }
.cadd__row { display: flex; align-items: center; gap: 8px; padding: 5px 4px; border-radius: var(--radius-sm); }
.cadd__row:hover { background: var(--l-surface-high); }
.cadd__row--added { opacity: .55; }
.cadd__check { flex: none; justify-content: center; }
.cadd__open, .cadd__file { display: flex; align-items: center; gap: 8px; min-width: 0; flex: 1; border: 0; background: transparent; color: var(--l-text); font-size: var(--fs-sm); text-align: left; cursor: pointer; padding: 0; }
.cadd__file { cursor: default; }
.cadd__nm { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.cadd__size { margin-left: auto; flex: none; font-size: var(--fs-xs); color: var(--l-text-dim); }
.cadd__empty, .cadd__err { margin-top: var(--sp-4); font-size: var(--fs-sm); color: var(--l-text-dim); }
.cadd__err { color: var(--l-danger); }
.cadd__spin { margin: var(--sp-6) auto; }
.cadd__count { margin-right: auto; font-size: var(--fs-sm); color: var(--l-text-dim); }
@media (max-width: 720px) {
  .cadd { grid-template-columns: 1fr; }
  .cadd__libs { flex-direction: row; flex-wrap: wrap; border-right: 0; padding-right: 0; }
}
</style>
