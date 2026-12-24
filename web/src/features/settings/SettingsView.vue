<script setup lang="ts">
// 「系统设置」页 —— 左侧视图导航 + 顶部搜索 + 右侧一项一页 + 底部 sticky 保存条。
//
// 导航项与面板视图严格 1:1(activeKey 即视图 id),点哪一项右侧就只显示那一页,
// 不再需要「切页签 + 页内滚动到锚点」这种容易错位的两层结构。
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { askConfirm } from '@/lib/confirm'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import SettingsPanel from '@/components/settings/SettingsPanel.vue'
import QualitySettings from '@/components/settings/QualitySettings.vue'
import ToolsSettings from '@/components/settings/ToolsSettings.vue'
import FeedbackSettings from './FeedbackSettings.vue'
import SettingsNav from './SettingsNav.vue'
import { findSettingsNavItem, settingsNavGroupOf, visibleSettingsNav, type SettingsNavItem } from './settingsNav'
import { useAuthStore } from '@/stores/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const from = computed(() => (typeof route.query.from === 'string' ? route.query.from : ''))
const query = ref('')
const activeKey = ref('general')
const dirty = ref(false)
const saving = ref(false)
const panel = ref<{ save: () => Promise<void> } | null>(null)
const feedbackPanel = ref<{ save: () => Promise<void> } | null>(null)

const activeItem = computed<SettingsNavItem | null>(() => findSettingsNavItem(activeKey.value, auth.isAdmin))
const activeGroup = computed(() => settingsNavGroupOf(activeKey.value, auth.isAdmin))
/** 当前可见的全部设置项（按导航顺序），用于「上一项 / 下一项」翻页。 */
const flatItems = computed<SettingsNavItem[]>(() => visibleSettingsNav(auth.isAdmin).flatMap((g) => g.items))
const currentIndex = computed(() => flatItems.value.findIndex((it) => it.key === activeKey.value))
const prevItem = computed<SettingsNavItem | null>(() => (currentIndex.value > 0 ? flatItems.value[currentIndex.value - 1] : null))
const nextItem = computed<SettingsNavItem | null>(() =>
  currentIndex.value >= 0 && currentIndex.value < flatItems.value.length - 1 ? flatItems.value[currentIndex.value + 1] : null,
)

/** 未保存草稿的离开确认:换设置项 / 跳别的路由 / 关页面都先问一声,避免静默丢改动。 */
async function confirmDiscard(): Promise<boolean> {
  if (!dirty.value) return true
  return askConfirm({
    title: '放弃未保存的修改？',
    text: '当前设置页还有未保存的改动，继续后将丢失这些修改。',
    confirmText: '放弃修改',
    cancelText: '继续编辑',
  })
}

async function pick(item: SettingsNavItem) {
  // 从搜索结果里点中后收起搜索：移动端导航会自动折叠，桌面端也回到完整分组。
  const changed = item.key !== activeKey.value
  if (changed && !(await confirmDiscard())) return
  query.value = ''
  activeKey.value = item.key
  if (!changed) return
  // 换页即离开上一页的未保存草稿:清掉旧页留下的保存条状态,避免在新页误显示「保存」。
  dirty.value = false
  saving.value = false
  // 换页后回到页面顶部:标题、面包屑和正文一起进视口,不会只剩半截内容。
  await nextTick()
  document.querySelector('.settings-page__head')?.scrollIntoView({ block: 'start', behavior: 'smooth' })
}

async function save() {
  if (saving.value) return
  if (activeKey.value === 'feedback') await feedbackPanel.value?.save()
  else await panel.value?.save()
}

/** Ctrl/⌘ + S：有未保存修改时直接触发当前页保存。 */
function onKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && !e.altKey && e.key.toLowerCase() === 's') {
    if (!dirty.value || activeKey.value === 'quality' || activeKey.value === 'tools') return
    e.preventDefault()
    void save()
  }
}

/** 支持 /settings?section=transcode 直达某一组(任务中心、文档里的深链都走这里)。 */
function applySection(section: unknown) {
  if (typeof section !== 'string' || !section) return
  const item = findSettingsNavItem(section, auth.isAdmin)
  if (item) void pick(item)
}

function onBeforeUnload(e: BeforeUnloadEvent) {
  if (!dirty.value) return
  e.preventDefault()
  e.returnValue = ''
}

onBeforeRouteLeave(async () => confirmDiscard())

onMounted(() => {
  applySection(route.query.section)
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('beforeunload', onBeforeUnload)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('beforeunload', onBeforeUnload)
})
watch(
  () => route.query.section,
  (v) => applySection(v),
)
</script>

<template>
  <div class="settings-page">
    <div class="settings-page__head">
      <div class="settings-page__headtxt">
        <p class="settings-page__crumb">
          <LnIcon name="settings" :size="13" />
          <span>系统设置</span>
          <template v-if="activeGroup">
            <span class="settings-page__sep">/</span>
            <span>{{ activeGroup }}</span>
          </template>
        </p>
        <h1 class="settings-page__title">
          <span v-if="activeItem" class="settings-page__titleic"><LnIcon :name="activeItem.icon" :size="17" /></span>
          <span class="settings-page__titletext">{{ activeItem?.label ?? '系统设置' }}</span>
          <span v-if="currentIndex >= 0" class="settings-page__pos">{{ currentIndex + 1 }} / {{ flatItems.length }}</span>
        </h1>
        <p class="settings-page__sub">{{ activeItem?.desc ?? '左侧按主题分组,点一项只看一页。' }}</p>
      </div>
      <LnBtn v-if="from" variant="ghost" @click="router.back()">
        <LnIcon name="chevron-left" :size="16" /> 返回
      </LnBtn>
    </div>

    <div class="settings-page__body">
      <SettingsNav
        v-model:query="query"
        :is-admin="auth.isAdmin"
        :active="activeKey"
        class="settings-page__nav"
        @select="pick"
      />
      <!-- 面板不再套一层卡片:分节卡片本身就是容器,少一层描边更干净 -->
      <div class="settings-page__main">
        <FeedbackSettings
          v-if="activeKey === 'feedback'"
          ref="feedbackPanel"
          @dirty="dirty = $event"
          @saving="saving = $event"
        />
        <SettingsPanel
          v-else-if="activeKey !== 'quality' && activeKey !== 'tools'"
          ref="panel"
          :view="activeKey"
          @dirty="dirty = $event"
          @saving="saving = $event"
        />
        <!-- 画质增强是管理端专属即时保存页(CRUD/toggle/settings),不接入底部草稿式保存条 -->
        <QualitySettings v-else-if="activeKey === 'quality'" />
        <!-- 外置工具同理:条目/开关/预设各自即时落库,挂的是 schema 驱动的动态表单而不是草稿页 -->
        <ToolsSettings v-else />

        <!-- 底部翻页:一项一页模式下按导航顺序快速切到上一项 / 下一项 -->
        <nav v-if="flatItems.length > 1" class="settings-page__pager" aria-label="设置项翻页">
          <LnBtn variant="tonal" class="settings-page__pbtn" :disabled="!prevItem" @click="prevItem && pick(prevItem)">
            <span class="settings-page__pbtn-tx settings-page__pbtn-tx--prev">
              <small><LnIcon name="chevron-left" :size="12" />上一项</small>
              <b>{{ prevItem?.label ?? '已是第一项' }}</b>
            </span>
          </LnBtn>
          <LnBtn variant="tonal" class="settings-page__pbtn settings-page__pbtn--next" :disabled="!nextItem" @click="nextItem && pick(nextItem)">
            <span class="settings-page__pbtn-tx settings-page__pbtn-tx--next">
              <small>下一项<LnIcon name="chevron-right" :size="12" /></small>
              <b>{{ nextItem?.label ?? '已是最后一项' }}</b>
            </span>
          </LnBtn>
        </nav>
      </div>
    </div>

    <div v-if="dirty" class="settings-page__savebar" data-testid="settings-savebar" role="status">
      <span class="settings-page__savetext">
        <span class="settings-page__savedot" aria-hidden="true" />
        <span class="settings-page__savetx">
          <b>有未保存的修改</b>
          <small>切换页面前请先保存，或按 Ctrl / ⌘ + S</small>
        </span>
      </span>
      <LnBtn variant="primary" size="sm" :loading="saving" data-testid="settings-save" @click="save()">
        保存
      </LnBtn>
    </div>
  </div>
</template>

<style scoped>
.settings-page {
  display: flex;
  flex-direction: column;
  gap: var(--sp-4);
  /* sticky 保存条浮在最后一张卡片之上,留足底部空白,滚到底也不会遮住最后一个字段 */
  padding-bottom: 112px;
}
/* 轻量页面头:标题 + 当前分组说明,底部一条细线把头部和正文分开 */
.settings-page__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-3);
  padding-bottom: var(--sp-3);
  border-bottom: var(--stroke) solid var(--l-outline);
  border-bottom: var(--stroke);  border-bottom: var(--stroke) solid color-mix(in srgb, var(--l-outline) 45%, transparent);
  scroll-margin-top: calc(var(--header-h) + var(--sp-3));
}
.settings-page__headtxt { min-width: 0; }
.settings-page__crumb {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0 0 var(--sp-2);
  font-size: var(--fs-xs);
  font-weight: 500;
  letter-spacing: 0.02em;
  color: var(--l-text-dim);
}
.settings-page__sep { opacity: 0.6; }
.settings-page__title {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  margin: 0;
  font-size: var(--fs-2xl);
  font-weight: 700;
  letter-spacing: -0.01em;
  line-height: 1.2;
}
/* 标题前的图标做成主色浅底小方块,比裸图标更有层次 */
.settings-page__titleic {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  flex: none;
  border-radius: var(--radius-sm);
  background: rgb(40 91 200 / 10%);
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 12%, transparent);
  color: var(--l-primary);
}
.settings-page__sub {
  margin: 6px 0 0;
  color: var(--l-text-dim);
  font-size: var(--fs-caption);
  max-width: 68ch;
  line-height: 1.6;
}
.settings-page__titletext { min-width: 0; overflow-wrap: anywhere; }
.settings-page__pos {
  flex: none; margin-left: var(--sp-2); padding: 1px 9px; border-radius: var(--radius-pill);
  border: var(--stroke) solid var(--l-outline); background: var(--l-surface);
  font-size: var(--fs-xs); font-weight: 600; color: var(--l-text-dim);
  letter-spacing: 0; font-variant-numeric: tabular-nums;
}
.settings-page__pager {
  display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: var(--sp-3);
  margin-top: var(--sp-4);
}
.settings-page__pbtn {
  width: 100%; justify-content: flex-start; min-height: var(--touch-target);
  padding: var(--sp-2) var(--sp-3); border-radius: var(--radius-md); text-align: left;
}
.settings-page__pbtn :deep(.ln-btn__text) { flex: 1; min-width: 0; white-space: normal; text-align: left; }
.settings-page__pbtn--next { justify-content: flex-end; }
.settings-page__pbtn--next :deep(.ln-btn__text) { text-align: right; }
.settings-page__pbtn:disabled { opacity: 0.5; }
.settings-page__pbtn-tx { display: flex; flex-direction: column; gap: 1px; min-width: 0; width: 100%; }
.settings-page__pbtn-tx--next { align-items: flex-end; }
.settings-page__pbtn-tx small {
  display: inline-flex; align-items: center; gap: 2px; font-size: var(--fs-xs);
  color: var(--l-text-dim); font-weight: 500;
}
.settings-page__pbtn-tx b {
  max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
  font-size: var(--fs-sm); font-weight: 600; color: var(--l-text);
}
.settings-page__body {
  display: grid;
  grid-template-columns: var(--sidebar-w) minmax(0, 1fr);
  gap: var(--sp-4);
  align-items: start;
}
.settings-page__main { min-width: 0; scroll-margin-top: var(--sp-3); }
/* 保存条:毛玻璃 + 上浮阴影 + 左侧警示点,始终贴着视口底部 */
.settings-page__savebar {
  position: sticky;
  bottom: var(--sp-3);
  z-index: 30;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--sp-3);
  margin-top: calc(-1 * var(--sp-1));
  padding: var(--sp-2) var(--sp-2) var(--sp-2) var(--sp-4);
  border: var(--stroke) solid var(--l-outline);
  border-left: 3px solid var(--l-primary);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  background: var(--l-surface);  background: color-mix(in srgb, var(--l-surface) 90%, transparent);
  -webkit-backdrop-filter: blur(14px) saturate(140%);
  backdrop-filter: blur(14px) saturate(140%);
  box-shadow: var(--sh-ink-stack);
  animation: savebar-in var(--dur) var(--ease);
}
@keyframes savebar-in {
  from { opacity: 0; transform: translateY(8px); }
  to { opacity: 1; transform: none; }
}
.settings-page__savetext {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: var(--fs-sm);
  font-weight: 500;
  color: var(--l-text);
  min-width: 0;
}
.settings-page__savetx { display: flex; flex-direction: column; gap: 1px; min-width: 0; }
.settings-page__savetx b { font-size: var(--fs-sm); font-weight: 600; color: var(--l-text); }
.settings-page__savetx small { font-size: var(--fs-xs); font-weight: 400; color: var(--l-text-dim); }
@media (max-width: 720px) {
  .settings-page__savetx small { display: none; }
  .settings-page__pos { margin-left: 0; }
}
.settings-page__savedot {
  width: 7px;
  height: 7px;
  flex: none;
  border-radius: 50%;
  background: var(--l-amber, #f2c879);
  box-shadow: var(--sh-ring-amber);
  animation: savedot-pulse 1.8s var(--ease) infinite;
}
@keyframes savedot-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.45; }
}

@media (prefers-reduced-motion: reduce) {
  .settings-page__savebar { animation: none; }
  .settings-page__savedot { animation: none; }
}

@media (max-width: 900px) {
  /* 外层 shell 在窄屏已是 12px 边距,页面不再额外收边 */
  .settings-page {
    gap: var(--sp-3);
    padding-bottom: 96px;
  }
  .settings-page__head { padding-bottom: var(--sp-2); }
  .settings-page__body { grid-template-columns: minmax(0, 1fr); gap: var(--sp-3); }
  .settings-page__nav { position: static; }
  .settings-page__title { font-size: var(--fs-lg); }
  .settings-page__titleic { width: 26px; height: 26px; border-radius: var(--radius-sm); }
  .settings-page__savebar {
    bottom: var(--sp-2);
    /* 给右下角的全局任务悬浮球让位,否则保存按钮会被压住 */
    padding-right: 68px;
  }
}

/* 窄屏主标题降到 20px(与 LnPageHead / 我的文件一致,避免每页各写一套) */
@media (max-width: 720px) {
  .settings-page__title { font-size: var(--fs-xl); }
}
</style>
