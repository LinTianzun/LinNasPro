<script setup lang="ts">
// 存储库「排除 / 媒体隐藏」可视化编辑。
//
// 一个存储库一张卡:
//   · 卡片头:库名 + 路径 + 只读/停用徽标 + 规则计数
//   · 两组规则(完全隐藏 / 仅媒体库隐藏),每条规则一个可删除的标签
//   · 输入框 + 添加按钮 + 「从目录选择」,支持回车提交
//   · 有改动时才出现「保存规则 / 放弃修改」,一次请求把该库的规则整体写回
//
// 保存走 /api/libs/update:必须把 name/path/readOnly/enabled 一起回传,
// 否则服务端会把 readOnly 当成 false 覆盖掉。
import { computed, onMounted, ref } from 'vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnInput from '@/components/ui/LnInput.vue'
import LnSpinner from '@/components/ui/LnSpinner.vue'
import { libs as apiLibs, updateLib, type Library } from '@/api/modules/system'
import { toast } from '@/stores/toast'
import { useAuthStore } from '@/stores/auth'
import FolderPickModal from '@/features/browse/FolderPickModal.vue'
import {
  RULE_META,
  addRule,
  canonicalRules,
  removeRule,
  sameRules,
  type RuleKind,
} from './libRules'

const auth = useAuthStore()
const editable = computed(() => auth.isAdmin)

const libs = ref<Library[]>([])
const loading = ref(false)
const loadError = ref('')
const saving = ref('')
/** 每个库的草稿(未保存的规则);没有 key 表示还没有改动。 */
const drafts = ref<Record<string, { exclude: string[]; mediaHide: string[] }>>({})
const inputs = ref<Record<string, string>>({})
const errors = ref<Record<string, string>>({})

const pickOpen = ref(false)
const pickLibId = ref('')
const pickKind = ref<RuleKind>('exclude')

function baseOf(lib: Library): { exclude: string[]; mediaHide: string[] } {
  return {
    exclude: canonicalRules(lib.exclude ?? []),
    mediaHide: canonicalRules(lib.mediaHide ?? []),
  }
}

function rulesOf(lib: Library, kind: RuleKind): string[] {
  return drafts.value[lib.id]?.[kind] ?? baseOf(lib)[kind]
}

function countOf(lib: Library, kind: RuleKind): number {
  return rulesOf(lib, kind).length
}

function dirtyOf(lib: Library): boolean {
  const d = drafts.value[lib.id]
  if (!d) return false
  return !sameRules(d.exclude, lib.exclude ?? []) || !sameRules(d.mediaHide, lib.mediaHide ?? [])
}

function keyOf(libId: string, kind: RuleKind): string {
  return `${libId}:${kind}`
}

function ensureDraft(lib: Library): { exclude: string[]; mediaHide: string[] } {
  const cur = drafts.value[lib.id] ?? baseOf(lib)
  drafts.value[lib.id] = { exclude: [...cur.exclude], mediaHide: [...cur.mediaHide] }
  return drafts.value[lib.id]
}

function setRules(lib: Library, kind: RuleKind, next: string[]) {
  const d = ensureDraft(lib)
  d[kind] = canonicalRules(next)
}

function addOne(lib: Library, kind: RuleKind) {
  if (!editable.value) return
  const key = keyOf(lib.id, kind)
  const raw = inputs.value[key] ?? ''
  if (!raw.trim()) return
  const res = addRule(rulesOf(lib, kind), raw, kind)
  errors.value[key] = res.error
  if (res.error) return
  if (res.added) {
    setRules(lib, kind, res.list)
    inputs.value[key] = ''
  }
}

function delOne(lib: Library, kind: RuleKind, item: string) {
  if (!editable.value) return
  errors.value[keyOf(lib.id, kind)] = ''
  setRules(lib, kind, removeRule(rulesOf(lib, kind), item))
}

function resetLib(lib: Library) {
  delete drafts.value[lib.id]
  errors.value[keyOf(lib.id, 'exclude')] = ''
  errors.value[keyOf(lib.id, 'mediaHide')] = ''
}

async function saveLib(lib: Library) {
  if (!editable.value || saving.value) return
  const d = drafts.value[lib.id]
  if (!d) return
  saving.value = lib.id
  try {
    const updated = await updateLib(lib.id, {
      name: lib.name,
      path: lib.path,
      readOnly: !!lib.readOnly,
      enabled: lib.enabled,
      exclude: d.exclude,
      mediaHide: d.mediaHide,
    })
    const i = libs.value.findIndex((l) => l.id === lib.id)
    if (i >= 0) {
      // 服务端会做一次归一(祖先覆盖后代),以返回值为准。
      libs.value[i] = { ...libs.value[i], ...updated, exclude: updated?.exclude ?? d.exclude, mediaHide: updated?.mediaHide ?? d.mediaHide }
    }
    delete drafts.value[lib.id]
    toast(`${lib.name} 的规则已保存`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '保存规则失败', 'err')
  } finally {
    saving.value = ''
  }
}

function openPick(lib: Library, kind: RuleKind) {
  if (!editable.value) return
  pickLibId.value = lib.id
  pickKind.value = kind
  pickOpen.value = true
}

/** 目录选择器返回的是虚拟路径(/lib1/照片/私密),这里换算成相对库根的路径。 */
function onPicked(vpath: string) {
  pickOpen.value = false
  const lib = libs.value.find((l) => l.id === pickLibId.value)
  if (!lib) return
  const prefix = `/${lib.id}`
  if (!vpath.startsWith(prefix)) {
    toast('只能添加当前存储库里的目录', 'err')
    return
  }
  const rel = vpath.slice(prefix.length)
  if (!rel) {
    toast('存储库根目录不能加入规则', 'err')
    return
  }
  errors.value[keyOf(lib.id, pickKind.value)] = ''
  const res = addRule(rulesOf(lib, pickKind.value), rel, pickKind.value)
  if (res.error) {
    toast(res.error, 'err')
    return
  }
  if (res.added) setRules(lib, pickKind.value, res.list)
}

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    libs.value = await apiLibs()
    drafts.value = {}
  } catch (e) {
    loadError.value = e instanceof Error ? e.message : '读取存储库失败'
  } finally {
    loading.value = false
  }
}

onMounted(load)

defineExpose({ reload: load })
</script>

<template>
  <div class="librules" data-testid="lib-rules">
    <div v-if="loading" class="librules__loading"><LnSpinner /></div>
    <p v-else-if="loadError" class="librules__error">{{ loadError }}</p>
    <LnEmptyState v-else-if="libs.length === 0" compact icon="folder" class="librules__empty" title="还没有存储库" hint="先去「存储空间」或「系统设置 → 存储与索引」添加一个。" />

    <article v-for="lib in libs" :key="lib.id" class="librule" :data-testid="`librule-${lib.id}`">
      <header class="librule__head">
        <span class="librule__ic"><LnIcon :name="lib.enabled ? 'drive' : 'minus-circle'" :size="16" /></span>
        <span class="librule__name">{{ lib.name }}</span>
        <span v-if="lib.readOnly" class="librule__badge">只读</span>
        <span v-if="!lib.enabled" class="librule__badge librule__badge--off">已停用</span>
        <code class="librule__path" :title="lib.path">{{ lib.path }}</code>
        <span class="librule__count">
          {{ countOf(lib, 'exclude') }} 条排除 · {{ countOf(lib, 'mediaHide') }} 条媒体隐藏
        </span>
      </header>

      <div v-for="kind in (['exclude', 'mediaHide'] as RuleKind[])" :key="kind" class="librule__group">
        <div class="librule__group-head">
          <span class="librule__group-title">{{ RULE_META[kind].title }}</span>
          <span class="librule__group-desc">{{ RULE_META[kind].desc }}</span>
        </div>

        <div v-if="countOf(lib, kind) > 0" class="librule__chips">
          <span
            v-for="(item, i) in rulesOf(lib, kind)"
            :key="item"
            class="librule__chip"
            :data-testid="`librule-${kind === 'exclude' ? 'exclude' : 'media'}-chip-${i}`"
          >
            <LnIcon :name="kind === 'exclude' ? 'minus-circle' : 'eye-off'" :size="12" />
            <span class="librule__chip-t">{{ item }}</span>
            <button
              v-if="editable"
              class="librule__chip-x"
              type="button"
              :title="`移除规则 ${item}`"
              :data-testid="`librule-${kind === 'exclude' ? 'exclude' : 'media'}-del-${i}`"
              @click="delOne(lib, kind, item)"
            >
              ×
            </button>
          </span>
        </div>
        <p v-else class="librule__empty">{{ RULE_META[kind].empty }}</p>

        <div v-if="editable" class="librule__add">
          <LnInput
            v-model="inputs[keyOf(lib.id, kind)]"
            :data-testid="`librule-${kind === 'exclude' ? 'exclude' : 'media'}-input-${lib.id}`"
            @enter="addOne(lib, kind)"
          />
          <LnBtn
            variant="tonal"
            size="sm"
            icon="plus"
            :data-testid="`librule-${kind === 'exclude' ? 'exclude' : 'media'}-add-${lib.id}`"
            @click="addOne(lib, kind)"
          >
            添加
          </LnBtn>
          <LnBtn
            variant="ghost"
            size="sm"
            icon="folder"
            :data-testid="`librule-pick-${kind === 'exclude' ? 'exclude' : 'media'}-${lib.id}`"
            @click="openPick(lib, kind)"
          >
            从目录选择
          </LnBtn>
        </div>
        <p class="librule__hint">{{ RULE_META[kind].hint }}</p>
        <p
          v-if="errors[keyOf(lib.id, kind)]"
          class="librule__err"
          :data-testid="`librule-${kind === 'exclude' ? 'exclude' : 'media'}-err-${lib.id}`"
        >
          {{ errors[keyOf(lib.id, kind)] }}
        </p>
      </div>

      <footer v-if="editable" class="librule__foot">
        <span v-if="dirtyOf(lib)" class="librule__dirty" :data-testid="`librule-dirty-${lib.id}`">
          <LnIcon name="alert" :size="13" /> 有未保存的改动
        </span>
        <span v-else class="librule__saved">与服务端一致</span>
        <div class="librule__actions">
          <LnBtn v-if="dirtyOf(lib)" variant="ghost" size="sm" :data-testid="`librule-reset-${lib.id}`" @click="resetLib(lib)">
            放弃修改
          </LnBtn>
          <LnBtn
            variant="primary"
            size="sm"
            :disabled="!dirtyOf(lib)"
            :loading="saving === lib.id"
            :data-testid="`librule-save-${lib.id}`"
            @click="saveLib(lib)"
          >
            保存规则
          </LnBtn>
        </div>
      </footer>
    </article>

    <p v-if="!editable" class="librules__note">只读账号可以查看规则,但不能修改。</p>

    <FolderPickModal v-model:open="pickOpen" @confirm="onPicked" />
  </div>
</template>

<style scoped>
.librules {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.librules__loading {
  display: grid;
  place-items: center;
  padding: 20px 0;
}
.librules__empty,
.librules__error,
.librules__note {
  margin: 0;
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.librules__error {
  color: var(--l-danger, #d33);
}
.librule {
  border: 1px solid var(--l-border);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  padding: 14px 16px 12px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.librule__head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.librule__ic {
  display: grid;
  place-items: center;
  width: 26px;
  height: 26px;
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  color: var(--l-primary);
}
.librule__name {
  font-size: var(--fs-md);
  font-weight: 600;
  color: var(--l-text);
}
.librule__badge {
  font-size: var(--fs-xs);
  padding: 1px 6px;
  border-radius: var(--radius-sm);
  border: 1px solid var(--l-border);
  color: var(--l-text-dim);
}
.librule__badge--off {
  border-style: dashed;
}
.librule__path {
  flex: 1 1 240px;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.librule__count {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.librule__group {
  display: flex;
  flex-direction: column;
  gap: 7px;
  padding-top: 10px;
  border-top: 1px dashed var(--l-border);
}
.librule__group-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
}
.librule__group-title {
  font-size: var(--fs-sm);
  font-weight: 600;
  color: var(--l-text);
}
.librule__group-desc {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.librule__chips {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.librule__chip {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 3px 4px 3px 8px;
  border-radius: var(--radius-pill);
  border: 1px solid var(--l-border);
  background: var(--l-surface-high);
  font-size: var(--fs-caption);
  color: var(--l-text);
  max-width: 100%;
}
.librule__chip-t {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.librule__chip-x {
  display: grid;
  place-items: center;
  width: 18px;
  height: 18px;
  border: 0;
  border-radius: var(--radius-pill);
  background: transparent;
  color: var(--l-text-dim);
  cursor: pointer;
  font-size: var(--fs-sm);
  line-height: 1;
}
.librule__chip-x:hover {
  background: var(--l-surface);
  background: var(--l-text);  background: color-mix(in srgb, var(--l-text) 8%, transparent);
  color: var(--l-text);
}
.librule__empty {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.librule__add {
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.librule__add :deep(.ln-input) {
  flex: 1 1 240px;
  min-width: 160px;
}
.librule__hint {
  margin: 0;
  font-size: var(--fs-xs);
  color: var(--l-text-dim);
}
.librule__err {
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--l-danger, #d33);
}
.librule__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding-top: 10px;
  border-top: 1px solid var(--l-border);
}
.librule__dirty {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: var(--fs-caption);
  color: var(--l-amber);
}
.librule__saved {
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.librule__actions {
  display: inline-flex;
  gap: 8px;
}
</style>
