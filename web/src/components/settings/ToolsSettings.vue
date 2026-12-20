<script setup lang="ts">
// 外置工具管理页(E04,§10.3/§10.4)。
//
// 三块内容:
//   1. 已添加条目:列表 + 启用开关 + 编辑 + 删除(删内置条目要二次确认,它会随预设重建);
//   2. 预设库:只读卡片浏览 + 一键添加(ToolsPresets);
//   3. 动态表单:创建/编辑共用一张 schema 驱动的表单(ToolsDynamicForm)。
//
// 与设置页其它页的区别:这一页是**即时保存**(每个动作各自落库),不参与底部草稿式保存条,
// 因此由 SettingsView 单独分支渲染(与 QualitySettings 同一套约定)。
import { computed, onMounted, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import AggStatusTag from '@/features/browse/AggStatusTag.vue'
import SettingsSection from '@/components/settings/SettingsSection.vue'
import ToolsDynamicForm from '@/components/settings/ToolsDynamicForm.vue'
import ToolsPresets from '@/components/settings/ToolsPresets.vue'
import ToolsCapBadge from '@/components/settings/ToolsCapBadge.vue'
import { useAuthStore } from '@/stores/auth'
import { useToolsStore } from '@/stores/tools'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import type { ToolEntry } from '@/api/modules/tools'
import {
  MODE_LABELS,
  clientScopeLabel,
  describeActivation,
  entryIsPartiallyLocked,
  sensitiveFieldsOf,
} from '@/lib/toolsSchema'

const auth = useAuthStore()
const tools = useToolsStore()

const formOpen = ref(false)
const editing = ref<ToolEntry | null>(null)
const busyId = ref('')

const list = computed(() => tools.tools)
const enabled = computed(() => tools.enabledCount)

onMounted(() => {
  void tools.loadManage()
})

function typeLabel(t: ToolEntry): string {
  return `${t.type} 类`
}

function modeLabel(t: ToolEntry): string {
  return MODE_LABELS[t.activation.mode] ?? t.activation.mode
}

function clientsLabel(t: ToolEntry): string {
  return (t.clients ?? []).map(clientScopeLabel).join(' / ')
}

function lockedFields(t: ToolEntry): string {
  return sensitiveFieldsOf(t.source).join(', ')
}

function openCreate(): void {
  editing.value = null
  formOpen.value = true
}

function openEdit(t: ToolEntry): void {
  editing.value = t
  formOpen.value = true
}

function onSaved(t: ToolEntry): void {
  toast(`已保存「${t.name || t.id}」`, 'ok')
}

async function onToggle(t: ToolEntry, v: boolean): Promise<void> {
  // 开关自己先动(乐观),失败由 store 回滚,这里只给一句提示
  const ok = await tools.toggle(t.id, v)
  if (!ok) toast(tools.manageError || '切换启用状态失败', 'err')
}

async function onDelete(t: ToolEntry): Promise<void> {
  if (busyId.value) return
  const builtin = t.source === 'builtin'
  const ok = await askConfirm({
    title: `删除工具「${t.name || t.id}」?`,
    text: builtin
      ? '这是预设生成的内置条目:删除后可再次从预设库一键添加(不会恢复你改过的文案)。'
      : '删除后「更多」面板里立刻不再出现该工具,已发出的激活票据随之失效。',
    confirmText: '删除',
    danger: true,
  })
  if (!ok) return
  busyId.value = t.id
  try {
    await tools.remove(t.id)
    toast(`已删除「${t.name || t.id}」`, 'ok')
  } catch (e) {
    toast(e instanceof Error ? e.message : '删除失败', 'err')
  } finally {
    busyId.value = ''
  }
}
</script>

<template>
  <div class="toolsset" data-testid="tools-settings">
    <p v-if="!auth.isAdmin" class="toolsset__gate">
      <LnIcon name="lock" :size="14" />
      <span>外置工具由管理员配置;普通账号可以在播放器「更多」面板里使用已启用的工具。</span>
    </p>

    <template v-if="auth.isAdmin">
      <div v-if="tools.manageError" class="toolsset__banner" role="alert" data-testid="tools-error">
        <LnIcon name="alert" :size="14" />
        <span>{{ tools.manageError }}</span>
        <LnBtn size="sm" variant="ghost" icon="refresh" @click="tools.loadManage(true)">重试</LnBtn>
      </div>

      <SettingsSection
        id="tools-list"
        title="已添加的工具"
        :desc="`共 ${list.length} 个条目,其中 ${enabled} 个已启用;启用后才会出现在播放器「更多」面板。`"
      >
        <div class="toolsset__head">
          <span class="toolsset__meta">条目变更会递增 revision,已发出的激活票据立即失效</span>
          <LnBtn variant="primary" size="sm" icon="plus" data-testid="tools-create" @click="openCreate">
            新建工具
          </LnBtn>
        </div>

        <p v-if="tools.manageLoading && list.length === 0" class="toolsset__empty">正在读取…</p>
        <p v-else-if="list.length === 0" class="toolsset__empty">
          还没有任何外置工具。可以从下面的预设库一键添加,或自己新建一个。
        </p>

        <ul v-else class="toolsset__list">
          <li
            v-for="t in list"
            :key="t.id"
            class="toolsset__row"
            :class="{ 'toolsset__row--off': !t.enabled }"
            :data-tool="t.id"
          >
            <div class="toolsset__main">
              <div class="toolsset__title">
                <LnIcon :name="t.icon || 'link'" :size="16" />
                <span class="toolsset__name">{{ t.name || t.id }}</span>
                <AggStatusTag :label="typeLabel(t)" tone="neutral" />
                <AggStatusTag :label="modeLabel(t)" tone="neutral" />
                <AggStatusTag v-if="t.source === 'builtin'" label="预设内置" tone="info" icon="lock" />
                <AggStatusTag v-if="!t.enabled" label="已停用" tone="neutral" />
              </div>
              <p v-if="t.description" class="toolsset__desc">{{ t.description }}</p>
              <p class="toolsset__line">
                <span>{{ clientsLabel(t) }}</span>
                <span v-if="!t.userUsable">· 仅管理员可用</span>
                <span v-if="t.presetVersion">· 预设 v{{ t.presetVersion }}</span>
              </p>
              <p v-if="describeActivation(t)" class="toolsset__line toolsset__line--dim">
                {{ describeActivation(t) }}
              </p>
              <div class="toolsset__caps">
                <ToolsCapBadge v-for="c in t.capabilities ?? []" :key="c" :value="c" compact />
              </div>
              <p v-if="entryIsPartiallyLocked(t)" class="toolsset__line toolsset__line--dim">
                敏感字段只读:{{ lockedFields(t) }}
              </p>
            </div>

            <div class="toolsset__ops">
              <label class="toolsset__switch" :title="t.enabled ? '停用' : '启用'">
                <input
                  type="checkbox"
                  role="switch"
                  :aria-checked="t.enabled"
                  :checked="t.enabled"
                  :data-testid="`tools-toggle-${t.id}`"
                  @change="onToggle(t, ($event.target as HTMLInputElement).checked)"
                />
                <span>{{ t.enabled ? '已启用' : '已停用' }}</span>
              </label>
              <LnBtn size="sm" icon="edit" :data-testid="`tools-edit-${t.id}`" @click="openEdit(t)">编辑</LnBtn>
              <LnBtn
                size="sm"
                variant="danger"
                icon="trash"
                :loading="busyId === t.id"
                :data-testid="`tools-del-${t.id}`"
                @click="onDelete(t)"
              >删除</LnBtn>
            </div>
          </li>
        </ul>
      </SettingsSection>

      <SettingsSection
        id="tools-presets"
        title="预设库"
        desc="内嵌只读模板:没有可执行文件、没有路径字段;添加后得到的是由你决定是否启用的条目。"
      >
        <ToolsPresets />
      </SettingsSection>

      <SettingsSection
        id="tools-safety"
        title="边界说明"
        desc="这三条是框架层的事,不靠管理员自觉。"
        :default-open="false"
      >
        <ul class="toolsset__rules">
          <li>
            <b>A 类</b>只做「抓屏后处理」的指引:播放器画面由本机浏览器渲染,框架只给出步骤与热键,
            不启动、不接管、不捆绑任何程序。
          </li>
          <li>
            <b>B 类</b>只拼一个短时效只读票据深链,交给系统注册的外部播放器;票据随条目 revision 变更即时失效。
          </li>
          <li>
            <b>C 类</b>只用服务端固定转码档位;受限命令(exec)默认关闭,只能从 allowlist 里选 binaryKey,
            不接受路径,且不从预设一键放行。
          </li>
        </ul>
      </SettingsSection>
    </template>

    <ToolsDynamicForm v-model="formOpen" :entry="editing" @saved="onSaved" />
  </div>
</template>

<style scoped>
.toolsset { display: flex; flex-direction: column; gap: var(--sp-4); }
.toolsset__gate,
.toolsset__banner {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  padding: var(--sp-2) var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  font-size: var(--fs-sm);
  color: var(--l-text-dim);
}
.toolsset__banner { color: var(--l-danger); border-color: var(--l-danger); border-color: color-mix(in srgb, var(--l-danger) 40%, transparent); }
.toolsset__banner > span { flex: 1; min-width: 0; }
.toolsset__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-bottom: var(--sp-3);
}
.toolsset__meta { font-size: var(--fs-caption); color: var(--l-text-dim); }
.toolsset__empty { padding: var(--sp-4) 0; font-size: var(--fs-sm); color: var(--l-text-dim); text-align: center; }
.toolsset__list { display: flex; flex-direction: column; gap: var(--sp-2); margin: 0; padding: 0; list-style: none; }
.toolsset__row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-3);
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
/* 悬停=描边+底色(不加 box-shadow,见 AGENTS.md 扁平约束) */
.toolsset__row:hover { border-color: var(--l-primary); border-color: color-mix(in srgb, var(--l-primary) 45%, var(--l-outline)); background: var(--l-surface-high); }
.toolsset__row--off { opacity: 0.72; }
.toolsset__main { display: flex; flex-direction: column; gap: 4px; min-width: 0; flex: 1; }
.toolsset__title { display: flex; align-items: center; flex-wrap: wrap; gap: var(--sp-2); }
.toolsset__name { font-size: var(--fs-md); font-weight: var(--fw-semibold); color: var(--l-text); }
.toolsset__desc { margin: 0; font-size: var(--fs-sm); color: var(--l-text); }
.toolsset__line { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); display: flex; flex-wrap: wrap; gap: 4px; }
.toolsset__line--dim { opacity: 0.85; }
.toolsset__caps { display: flex; flex-wrap: wrap; gap: 4px; }
.toolsset__ops { display: flex; align-items: center; gap: var(--sp-2); flex: none; flex-wrap: wrap; justify-content: flex-end; }
.toolsset__switch {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  cursor: pointer;
}
.toolsset__switch input[role='switch'] {
  appearance: none;
  -webkit-appearance: none;
  position: relative;
  width: 38px;
  height: 21px;
  flex: none;
  margin: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-pill);
  background: var(--l-ink);
  cursor: pointer;
  transition: background-color var(--dur-fast) var(--ease), border-color var(--dur-fast) var(--ease);
}
.toolsset__switch input[role='switch']::after {
  content: '';
  position: absolute;
  top: 2px;
  left: 2px;
  width: 15px;
  height: 15px;
  border-radius: 50%;
  background: var(--l-text-dim);
  transition: transform var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.toolsset__switch input[role='switch']:checked { background: var(--l-primary); border-color: var(--l-primary); }
.toolsset__switch input[role='switch']:checked::after { background: var(--l-on-primary); transform: translateX(17px); }
.toolsset__rules { margin: 0; padding-left: 18px; display: flex; flex-direction: column; gap: var(--sp-2); font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.65; }
.toolsset__rules b { color: var(--l-text); }
@media (max-width: 720px) {
  .toolsset__row { flex-direction: column; }
  .toolsset__ops { width: 100%; justify-content: flex-start; }
}
</style>
