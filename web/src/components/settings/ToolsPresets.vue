<script setup lang="ts">
// 预设库卡片(E04 §3.2/§3.3):只读内嵌预设 → 浏览 → 一键添加。
//
// 三条 UI 取向:
//   1. 预设库**只读**:这里没有任何「上传 / 编辑模板 / 填 exe 路径」入口,唯一的写动作是「添加」;
//      添加前先弹 defaultNote 确认框,把诚实边界(需客户端安装 / 需自备授权 / 不捆绑程序)讲清楚。
//   2. 风险色与能力标签走 AggStatusTag(不手写带色 chip);风险等级表外值降级成「风险未知」,
//      不冒充「低风险」。
//   3. 已添加态按 presetId 回填(store.addedPresetIds),重复添加被服务端拒绝时也把卡片切到已添加,
//      避免用户反复点同一个按钮。
import { computed, ref } from 'vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import AggStatusTag from '@/features/browse/AggStatusTag.vue'
import ToolsCapBadge from './ToolsCapBadge.vue'
import { useToolsStore } from '@/stores/tools'
import { toast } from '@/stores/toast'
import { askConfirm } from '@/lib/confirm'
import type { ToolPreset } from '@/api/modules/tools'
import { capabilityBadges, prerequisiteLabels, riskMeta } from '@/lib/toolsCapabilities'

const tools = useToolsStore()
const adding = ref('')
/** 服务端已拒绝过(或本地已知)已添加的预设:即使列表还没刷新也先显示「已添加」。 */
const addedLocal = ref(new Set<string>())

const presetValue = computed(() => tools.presetVersion)
const items = computed(() => tools.presetList)

function isAdded(p: ToolPreset): boolean {
  return tools.addedPresetIds.has(p.id) || addedLocal.value.has(p.id)
}

function riskOf(p: ToolPreset) {
  return riskMeta(p.riskLevel)
}

function capsOf(p: ToolPreset) {
  return capabilityBadges(p.capabilities)
}

function prereqsOf(p: ToolPreset): string[] {
  return prerequisiteLabels(p.prerequisites)
}

async function add(p: ToolPreset) {
  if (adding.value || isAdded(p)) return
  const prereq = prereqsOf(p)
  const ok = await askConfirm({
    title: `添加预设「${p.name}」?`,
    text: [p.defaultNote || p.description || '', ...prereq.map((s) => `· ${s}`)].filter(Boolean).join('\n'),
    confirmText: p.builtinEnabled ? '添加并保持默认状态' : '添加',
    danger: false,
  })
  if (!ok) return
  adding.value = p.id
  try {
    await tools.fromPreset(p.id)
    addedLocal.value.add(p.id)
    toast(`已从预设添加「${p.name}」`, 'ok')
  } catch (e) {
    // 409 presetlib_already_added:服务端说明条目已存在,直接切到已添加态而不是报错
    const code = (e as { code?: string } | null)?.code
    if (code === 'presetlib_already_added') {
      addedLocal.value.add(p.id)
      toast('该预设已添加过', 'info')
    } else {
      toast(e instanceof Error ? e.message : '从预设添加失败', 'err')
    }
  } finally {
    adding.value = ''
  }
}
</script>

<template>
  <div class="toolpresets" data-testid="tools-presets">
    <div class="toolpresets__bar">
      <span class="toolpresets__meta">预设库版本 v{{ presetValue }} · 只读内嵌,不随 Web 写入变化</span>
      <span class="toolpresets__count">{{ items.length }} 条预设</span>
    </div>

    <p class="toolpresets__note">
      预设只是「模板 + 诚实说明」:里面既没有可执行文件,也没有路径字段;一键添加后得到的是
      <b>由你决定是否启用</b>的条目,自动生成的内容仍受同一套 schema 与能力标签闸门约束。
    </p>

    <ul v-if="items.length > 0" class="toolpresets__grid">
      <li v-for="p in items" :key="p.id" class="toolpresets__card" :data-preset="p.id">
        <div class="toolpresets__head">
          <LnIcon :name="p.icon || 'settings'" :size="18" class="toolpresets__icon" />
          <span class="toolpresets__name">{{ p.name }}</span>
          <span class="toolpresets__type" :data-type="p.type">{{ p.type }} 类</span>
          <AggStatusTag :label="riskOf(p).label" :tone="riskOf(p).tone" icon="alert" :data-status="riskOf(p).value" />
          <AggStatusTag
            v-if="p.builtinEnabled"
            label="默认启用"
            tone="info"
            icon="check"
            data-testid="preset-default-on"
          />
        </div>

        <p v-if="p.description" class="toolpresets__desc">{{ p.description }}</p>

        <div v-if="capsOf(p).length > 0" class="toolpresets__caps">
          <ToolsCapBadge v-for="c in capsOf(p)" :key="c.value" :value="c.value" compact />
        </div>

        <p v-if="prereqsOf(p).length > 0" class="toolpresets__prereq">
          <LnIcon name="info" :size="13" />
          <span>{{ prereqsOf(p).join(' · ') }}</span>
        </p>

        <p v-if="p.defaultNote" class="toolpresets__defnote">{{ p.defaultNote }}</p>

        <div class="toolpresets__foot">
          <span class="toolpresets__ver">模板 v{{ p.presetVersion }}</span>
          <LnBtn
            v-if="isAdded(p)"
            size="sm"
            variant="ghost"
            icon="check"
            disabled
            :data-testid="`preset-added-${p.id}`"
          >
            已添加
          </LnBtn>
          <LnBtn
            v-else
            size="sm"
            variant="tonal"
            icon="plus"
            :loading="adding === p.id"
            :disabled="adding !== ''"
            :data-testid="`preset-add-${p.id}`"
            @click="add(p)"
          >
            一键添加
          </LnBtn>
        </div>
      </li>
    </ul>
    <p v-else-if="tools.manageLoading" class="toolpresets__empty">正在读取预设库…</p>
    <p v-else class="toolpresets__empty">服务端未下发任何预设(内嵌文件缺失或版本过旧)。</p>
  </div>
</template>

<style scoped>
.toolpresets { display: flex; flex-direction: column; gap: var(--sp-3); }
.toolpresets__bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  flex-wrap: wrap;
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
}
.toolpresets__note {
  margin: 0;
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface-high);
  font-size: var(--fs-caption);
  color: var(--l-text-dim);
  line-height: 1.6;
}
.toolpresets__note b { color: var(--l-text); font-weight: var(--fw-semibold); }
.toolpresets__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: var(--sp-3);
  margin: 0;
  padding: 0;
  list-style: none;
}
.toolpresets__card {
  display: flex;
  flex-direction: column;
  gap: var(--sp-2);
  padding: var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-md);
  background: var(--l-surface);
  transition: border-color var(--dur-fast) var(--ease), background var(--dur-fast) var(--ease);
}
/* 悬停只做「描边 + 底色」,不加 box-shadow(仓库扁平约束) */
.toolpresets__card:hover {
  border-color: var(--l-primary);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 42%, var(--l-outline));
  background: var(--l-surface-high);
}
.toolpresets__head {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  flex-wrap: wrap;
}
.toolpresets__icon { color: var(--l-primary); }
.toolpresets__name { font-weight: var(--fw-semibold); font-size: var(--fs-md); }
.toolpresets__type {
  font-size: var(--fs-micro);
  color: var(--l-text-dim);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-xs);
  padding: 0 5px;
}
.toolpresets__desc { margin: 0; font-size: var(--fs-sm); color: var(--l-text); line-height: 1.55; }
.toolpresets__caps { display: flex; flex-wrap: wrap; gap: var(--sp-1); }
.toolpresets__prereq {
  display: flex;
  align-items: flex-start;
  gap: 5px;
  margin: 0;
  font-size: var(--fs-caption);
  color: var(--l-amber);
  line-height: 1.5;
}
.toolpresets__defnote { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); line-height: 1.5; }
.toolpresets__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-2);
  margin-top: auto;
  padding-top: var(--sp-2);
  border-top: var(--stroke) solid var(--l-outline);
}
.toolpresets__ver { font-size: var(--fs-micro); color: var(--l-text-dim); }
.toolpresets__empty { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); }
</style>
