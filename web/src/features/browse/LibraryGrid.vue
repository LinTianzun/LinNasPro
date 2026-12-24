<script setup lang="ts">
// 「全部文件」= 各存储库的根；跨库不能批量操作，故卡片不带勾选。
// 单击 = 选中并在右侧显示库信息；双击 = 进入该库。
// 视觉按参考图:白底圆角卡片 + 顶部淡色渐变封面区 + 居中圆角字母图标 + 名称/用量/进度条/文件数与占比。
// 管理员卡片右上角常显「⋯」:重命名 / 管理存储库,不必再进系统设置找。
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import LnEmptyState from '@/components/ui/LnEmptyState.vue'
import LnMenu from '@/components/ui/LnMenu.vue'
import LnModal from '@/components/ui/LnModal.vue'
import LnField from '@/components/ui/LnField.vue'
import LnInput from '@/components/ui/LnInput.vue'
import AggStatusTag from './AggStatusTag.vue'
import { libUpdate, type OverviewResp } from '@/api/modules/storage'
import { fmtSize } from '@/lib/format'
import { libCapacity, libInitial } from '@/lib/libraryCard'
import { toast } from '@/stores/toast'

type LibInfo = OverviewResp['libs'][number]

const props = withDefaults(
  defineProps<{
    libs: LibInfo[]
    activeId?: string
    mode?: 'list' | 'grid'
    /** 仅管理员显示卡片「⋯」管理入口(服务端 /api/libs/update 也是 admin-only)。 */
    canManage?: boolean
  }>(),
  { activeId: '', mode: 'grid', canManage: false },
)
const emit = defineEmits<{
  (e: 'select', lib: LibInfo): void
  (e: 'open', lib: LibInfo): void
  (e: 'updated', lib: { id: string; name: string }): void
}>()

const router = useRouter()
const TONES = ['blue', 'purple', 'teal'] as const
const MENU_ITEMS = [
  { key: 'rename', label: '重命名', icon: 'edit' },
  { key: 'manage', label: '管理存储库', icon: 'settings' },
]

const menuId = ref('')
const renameOpen = ref(false)
const renameId = ref('')
const renameValue = ref('')
const renameBusy = ref(false)
const renameErr = ref('')

function toneOf(i: number): string {
  return TONES[i % TONES.length]
}
function cap(l: LibInfo) {
  return libCapacity(l)
}
function usageLabel(l: LibInfo): string {
  const c = cap(l)
  if (!l.totalMB) return '容量未知'
  return `已用 ${fmtSize(c.usedMB * 1024 * 1024)} / 共 ${fmtSize(l.totalMB * 1024 * 1024)}`
}
/**
 * 列表行的容量文案去掉「已用 / 共」两个词:进度条 + 右侧百分比已经把语义讲完了,
 * 留着只是把窄列撑到省略号。aria-label 仍用 usageLabel 的完整说法。
 */
function usageShort(l: LibInfo): string {
  const c = cap(l)
  if (!l.totalMB) return '容量未知'
  return `${fmtSize(c.usedMB * 1024 * 1024)} / ${fmtSize(l.totalMB * 1024 * 1024)}`
}
/** 服务端 mediaType 是 SSD / HDD / Unspecified;后者没有信息量,不占位。 */
function mediaLabel(l: LibInfo): string {
  const t = (l.mediaType || '').trim()
  return t && t.toLowerCase() !== 'unspecified' ? t.toUpperCase() : ''
}

function onMenuSelect(l: LibInfo, key: string): void {
  menuId.value = ''
  if (key === 'rename') {
    openRename(l)
    return
  }
  if (key === 'manage') {
    void router.push({ path: '/settings', query: { section: 'index' } })
  }
}

function openRename(l: LibInfo): void {
  renameId.value = l.id
  renameValue.value = l.name
  renameErr.value = ''
  renameOpen.value = true
}

async function submitRename(): Promise<void> {
  if (renameBusy.value) return
  const name = renameValue.value.trim()
  if (!name) {
    renameErr.value = '请输入存储库名称'
    return
  }
  const lib = props.libs.find((x) => x.id === renameId.value)
  if (!lib) {
    renameErr.value = '存储库不存在或已移除'
    return
  }
  if (name === lib.name) {
    renameOpen.value = false
    return
  }
  renameBusy.value = true
  renameErr.value = ''
  try {
    // 服务端会整体覆盖 readOnly,这里必须带当前值,避免重命名把只读库改成可写。
    await libUpdate({ id: lib.id, name, readOnly: !!lib.readOnly })
    emit('updated', { id: lib.id, name })
    toast(`已重命名为「${name}」`, 'ok')
    renameOpen.value = false
  } catch (e) {
    renameErr.value = e instanceof Error ? e.message : '重命名失败'
  } finally {
    renameBusy.value = false
  }
}
</script>

<template>
  <div class="libgrid" :class="{ 'libgrid--list': props.mode === 'list' }">
    <div
      v-for="(l, i) in props.libs"
      :key="l.id"
      class="libcard"
      role="button"
      tabindex="0"
      :data-testid="`lib-card-${l.id}`"
      :class="[
        `libcard--tone-${toneOf(i)}`,
        {
          'libcard--on': props.activeId === l.id,
          'libcard--off': l.offline,
          'libcard--list': props.mode === 'list',
          'libcard--menu-open': menuId === l.id,
        },
        `libcard--${cap(l).level}`,
      ]"
      :aria-label="`${l.name},${l.offline ? '离线' : l.readOnly ? '只读' : '在线'},${usageLabel(l)}`"
      :title="`${l.name} · ${l.path} · 双击进入`"
      @click="emit('select', l)"
      @dblclick="emit('open', l)"
      @keydown.enter.self.prevent="emit('open', l)"
      @keydown.space.self.prevent="emit('select', l)"
    >
      <!-- 列表模式:库标 + 文本 + 容量条 + 指标 + 进入箭头 -->
      <template v-if="props.mode === 'list'">
        <span class="libcard__mark" aria-hidden="true">{{ libInitial(l.name) }}</span>
        <span class="librow__main">
          <span class="librow__title">
            <span class="libcard__name" :title="l.name">{{ l.name }}</span>
            <!-- 列表行窄,状态标不带图标:文字 + 语义色已经够读,把宽度留给库名。 -->
            <AggStatusTag v-if="l.offline" label="离线" tone="warn" />
            <AggStatusTag v-else-if="l.readOnly" label="只读" tone="neutral" />
            <AggStatusTag v-if="mediaLabel(l)" :label="mediaLabel(l)" tone="info" />
          </span>
          <span class="librow__path" :title="l.path">{{ l.path }}</span>
        </span>
        <span class="librow__usage">
          <span class="librow__bar" aria-hidden="true"><i :style="{ width: cap(l).pct + '%' }" /></span>
          <span class="librow__used">{{ usageShort(l) }}</span>
        </span>
        <span class="librow__stat">
          <b>{{ cap(l).filesLabel }}</b>
          <small>{{ l.totalMB ? cap(l).pct + '% 已用' : '—' }}</small>
        </span>
        <span class="librow__go" :class="{ 'is-on': props.activeId === l.id }" aria-hidden="true">
          <LnIcon name="chevron-right" :size="16" />
        </span>
      </template>

      <!-- 网格模式:淡色渐变封面 + 圆角字母图标 + 名称 + 用量 + 进度条 + 文件数/占比 -->
      <template v-else>
        <div class="libcard__preview">
          <span class="libcard__mono" aria-hidden="true">{{ libInitial(l.name) }}</span>
          <AggStatusTag
            v-if="l.offline || l.readOnly"
            class="libcard__badge"
            :label="l.offline ? '离线' : '只读'"
            :tone="l.offline ? 'warn' : 'neutral'"
            :icon="l.offline ? 'alert' : 'lock'"
          />
        </div>
        <div class="libcard__body">
          <span class="libcard__name" :title="l.name">{{ l.name }}</span>
          <span class="libcard__meta">{{ usageLabel(l) }}</span>
          <div class="libcard__bar" aria-hidden="true"><i :style="{ width: cap(l).pct + '%' }" /></div>
          <div class="libcard__foot">
            <span>{{ cap(l).filesLabel }}</span>
            <span>{{ cap(l).pct }}%</span>
          </div>
        </div>
      </template>

      <!-- 卡片「⋯」:常显,不依赖 hover;点击不触发卡片选中/进入 -->
      <div
        v-if="props.canManage"
        class="libcard__menu"
        @dblclick.stop
      >
        <LnMenu
          :items="MENU_ITEMS"
          :open="menuId === l.id"
          @update:open="(v) => (menuId = v ? l.id : '')"
          @select="(key) => onMenuSelect(l, key)"
        >
          <button
            class="libcard__more"
            type="button"
            :title="`${l.name} 更多操作`"
            :aria-label="`${l.name} 更多操作`"
            :aria-expanded="menuId === l.id"
            :data-testid="`lib-more-${l.id}`"
            @dblclick.stop
          >
            <LnIcon name="more" :size="16" />
          </button>
        </LnMenu>
      </div>
    </div>
    <LnEmptyState
      v-if="!props.libs.length"
      compact
      icon="folder"
      class="libgrid__empty"
      title="还没有启用存储库"
      hint="可在「系统设置 → 存储与索引」或「存储空间」里添加。"
    />

    <LnModal v-model="renameOpen" title="重命名存储库" width="380px">
      <LnField label="存储库名称">
        <LnInput
          v-model="renameValue"
          data-testid="lib-rename-input"
          :maxlength="60"
          placeholder="输入新的存储库名称"
          @enter="submitRename"
        />
      </LnField>
      <p v-if="renameErr" class="libgrid__err" role="alert">{{ renameErr }}</p>
      <template #footer>
        <LnBtn variant="ghost" :disabled="renameBusy" @click="renameOpen = false">取消</LnBtn>
        <LnBtn variant="primary" :loading="renameBusy" data-testid="lib-rename-save" @click="submitRename">保存</LnBtn>
      </template>
    </LnModal>
  </div>
</template>

<style scoped>
.libgrid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(220px, 1fr));
  gap: var(--sp-4);
}
.libcard {
  --lib-tone: var(--l-primary);
  --lib-level: var(--lib-tone);
  position: relative;
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  color: var(--l-text);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease), box-shadow var(--dur-fast) var(--ease),
    transform var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.libcard:focus-visible { outline: 2px solid var(--lib-tone); outline-offset: 2px; }
.libcard--tone-blue { --lib-tone: var(--l-primary); }
.libcard--tone-purple { --lib-tone: #6366f1; }
.libcard--tone-teal { --lib-tone: #0d9488; }
.libcard:not(.libcard--on):not(.libcard--menu-open):hover {
  border-color: var(--l-outline); /* fallback: color-mix 不支持时 */
  border-color: var(--lib-tone);  border-color: color-mix(in srgb, var(--lib-tone) 55%, var(--l-outline));
  background: var(--l-surface); /* fallback: color-mix 不支持时 */
  background: var(--lib-tone);  background: color-mix(in srgb, var(--lib-tone) 4%, var(--l-surface));
  box-shadow: var(--sh-2);
  transform: translateY(-1px);
}
.libcard--menu-open { z-index: 30; }
/* 选中态:边框 + 内描边,零 box-shadow(与 AggCard / ShareCard 同一写法)。
   注意 outline 必须 2px 且 offset -2px —— 否则圆角外会露出方角。 */
.libcard--on {
  border-color: var(--lib-tone);
  outline: 2px solid var(--lib-tone);
  outline-offset: -2px;
  background: var(--l-surface);
  background: var(--lib-tone);  background: color-mix(in srgb, var(--lib-tone) 8%, var(--l-surface));
}
.libcard--off { opacity: 0.68; }

/* 容量告警配色:进度条与百分比一起变,列表模式不靠颜色也读得懂(百分比是文本)。 */
.libcard--warn { --lib-level: var(--l-amber); }
.libcard--high { --lib-level: var(--l-danger); }

.libcard__name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* ---------- 网格模式 ---------- */
.libcard__preview {
  position: relative;
  display: grid;
  place-items: center;
  height: 108px;
  overflow: hidden;
  border-radius: calc(var(--radius-lg) - var(--stroke)) calc(var(--radius-lg) - var(--stroke)) 0 0;
  background: var(--l-surface-high);
  background: linear-gradient(
    160deg,
    color-mix(in srgb, var(--lib-tone) 14%, var(--l-surface)),
    color-mix(in srgb, var(--lib-tone) 5%, var(--l-surface))
  );
}
.libcard__mono {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: var(--radius-md);
  background: var(--lib-tone);
  background: var(--lib-tone);  background: linear-gradient(135deg, color-mix(in srgb, var(--lib-tone) 72%, #fff), var(--lib-tone));
  color: #fff;
  font-size: var(--fs-xl);
  font-weight: 700;
  box-shadow: var(--sh-2);
}
/* 状态标在封面左上角,右上角让给常显「⋯」。 */
.libcard__preview .libcard__badge {
  position: absolute;
  top: 8px;
  left: 8px;
}
.libcard__body {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: var(--sp-3) var(--sp-4) var(--sp-3);
  text-align: center;
}
.libcard__name { font-size: var(--fs-md); font-weight: 700; }
.libcard__meta,
.libcard__foot {
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
}
.libcard__meta { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.libcard__bar {
  height: 5px;
  margin-top: 4px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  background: var(--lib-tone);  background: color-mix(in srgb, var(--lib-tone) 10%, var(--l-surface-high));
}
.libcard__bar > i,
.librow__bar > i {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: var(--lib-level);
  background: var(--lib-level);  background: linear-gradient(90deg, var(--lib-level), color-mix(in srgb, var(--lib-level) 72%, #fff));
  transition: width var(--dur) var(--ease);
}
.libcard__foot { display: flex; justify-content: space-between; gap: var(--sp-2); margin-top: 2px; }
.libcard--warn .libcard__foot > :last-child { color: var(--l-amber); }
.libcard--high .libcard__foot > :last-child { color: var(--l-danger); }

/* 卡片「⋯」:悬停/聚焦/菜单打开时显现,触屏常显兜底可点;网格定位右上角,列表作为最后一列。 */
.libcard__menu {
  position: absolute;
  top: 8px;
  right: 8px;
  z-index: 2;
}
.libcard__more {
  display: inline-grid;
  place-items: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface); /* fallback */
  background: var(--l-surface);  background: color-mix(in srgb, var(--l-surface) 90%, transparent);
  color: var(--l-text-dim);
  cursor: pointer;
  opacity: 0;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease),
    border-color var(--dur-fast) var(--ease), background-color var(--dur-fast) var(--ease);
}
.libcard:hover .libcard__more,
.libcard__more:focus-visible,
.libcard__more[aria-expanded='true'] { opacity: 1; }
@media (hover: none) { .libcard__more { opacity: 1; } }
.libcard__more:hover,
.libcard__more[aria-expanded='true'] {
  color: var(--lib-tone);
  border-color: var(--lib-tone);
  background: var(--l-surface);
}
.libcard__menu :deep(.ln-menu__pop) { min-width: 152px; }

.libgrid__empty {
  grid-column: 1 / -1;
  margin: 0;
  padding: var(--sp-8) var(--sp-5);
  color: var(--l-text-dim);
  font-size: var(--fs-sm);
  text-align: center;
}
.libgrid__err {
  margin: var(--sp-2) 0 0;
  color: var(--l-danger);
  font-size: var(--fs-xs);
}

/* ---------- 列表模式 ---------- */
.libgrid--list {
  grid-template-columns: 1fr;
  gap: 2px;
}
.libcard--list {
  display: grid;
  /* 库名列优先:右侧详情面板一开,主区只剩一半宽,状态标不能把库名挤成省略号。 */
  grid-template-columns: 40px minmax(0, 1.8fr) minmax(124px, 1fr) minmax(88px, auto) 28px 28px;
  align-items: center;
  gap: var(--sp-3);
  padding: 10px 10px 10px 12px;
  border-color: transparent;
  border-radius: var(--radius-md);
  background: transparent;
}
.libcard--list:hover {
  border-color: transparent;
  box-shadow: none;
  background: var(--l-surface);
  transform: none;
}
.libcard--list.libcard--on {
  border-color: var(--lib-tone); /* fallback: color-mix 不支持时 */
  border-color: var(--lib-tone);  border-color: color-mix(in srgb, var(--lib-tone) 45%, transparent);
  background: var(--l-surface-high); /* fallback: color-mix 不支持时 */
  background: var(--lib-tone);  background: color-mix(in srgb, var(--lib-tone) 10%, var(--l-surface));
  outline: none;
}
.libcard--list .libcard__menu {
  position: static;
  align-self: center;
  justify-self: end;
}
.libcard__mark {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: var(--radius-md);
  background: var(--lib-tone);
  background: var(--lib-tone);  background: linear-gradient(135deg, color-mix(in srgb, var(--lib-tone) 72%, #fff), var(--lib-tone));
  color: #fff;
  font-size: var(--fs-md);
  font-weight: 700;
  line-height: 1;
}
.libcard--off .libcard__mark { color: #fff; filter: saturate(0.5); }
.librow__main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.librow__title {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.librow__title .libcard__name { font-size: var(--fs-sm); font-weight: 600; }
/* 状态标不参与收缩,否则窄列下会先被压成「离…」而不是让库名省略。 */
.librow__title > :deep(.aggstatus) { flex: none; }
.librow__path {
  overflow: hidden;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  text-overflow: ellipsis;
  white-space: nowrap;
}
.librow__usage {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.librow__bar {
  display: block;
  height: 5px;
  overflow: hidden;
  border-radius: var(--radius-pill);
  background: var(--l-surface-high);
  background: var(--lib-tone);  background: color-mix(in srgb, var(--lib-tone) 10%, var(--l-surface-high));
}
.librow__used {
  overflow: hidden;
  color: var(--l-text-dim);
  font-size: var(--fs-xs);
  font-variant-numeric: tabular-nums;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.librow__stat {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.librow__stat b { color: var(--l-text); font-size: var(--fs-xs); font-weight: 500; }
.librow__stat small { color: var(--l-text-dim); font-size: var(--fs-xs); }
.libcard--warn .librow__stat small { color: var(--l-amber); }
.libcard--high .librow__stat small { color: var(--l-danger); }
.librow__go {
  display: grid;
  place-items: center;
  color: var(--l-text-dim);
  opacity: 0.55;
  transition: opacity var(--dur-fast) var(--ease), color var(--dur-fast) var(--ease);
}
.libcard--list:hover .librow__go { opacity: 1; }
.librow__go.is-on { color: var(--lib-tone); opacity: 1; }

/* 窄屏:省掉路径、指标列,只留库标 + 名称 + 容量 + 「⋯」。 */
@media (max-width: 720px) {
  .libcard--list {
    grid-template-columns: 36px minmax(0, 1fr) 88px 28px;
    gap: var(--sp-2);
  }
  .libcard__mark { width: 36px; height: 36px; }
  .librow__path,
  .librow__stat,
  .librow__go { display: none; }
}
</style>