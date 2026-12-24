<script setup lang="ts">
// 合集/收藏夹直连无 id 的友好引导:列出可进入的容器,或给出去聚合页的出口。
// 从 ComboView.vue 抽出,一是避免主文件行数超棘轮,二是这个引导态可独立复用。
import { computed } from 'vue'
import LnIcon from '@/components/ui/LnIcon.vue'
import LnBtn from '@/components/ui/LnBtn.vue'
import type { FavFolder } from '@/api/modules/favorites'
import type { Collection } from '@/api/modules/collection'

export interface ComboNoIdOption {
  id: string
  name: string
  count: number
}

const props = defineProps<{
  /** 容器类别文案:合集 / 收藏夹。 */
  kindLabel: string
  /** 上级范围文案:我的合集 / 我的收藏。 */
  scopeLabel: string
  /** 引导区图标。 */
  icon: string
  /** 可进入的容器数据(收藏夹或合集,二选一)。 */
  favItems: FavFolder[]
  collItems: Collection[]
}>()

defineEmits<{
  (e: 'open', option: ComboNoIdOption): void
  (e: 'goscope'): void
}>()

/** 把两个 store 的条目归一成 {id,name,count} 列表。 */
const options = computed<ComboNoIdOption[]>(() =>
  (props.favItems.length ? props.favItems : props.collItems).map((x) => ({
    id: x.id,
    name: x.name,
    count: 'count' in x ? (x.count ?? x.entries.length) : x.entries.length,
  })),
)
</script>

<template>
  <div class="noid" data-testid="combo-noid">
    <div class="noid__card">
      <span class="noid__ic"><LnIcon :name="icon" :size="26" /></span>
      <h2 class="noid__title">请选择一个{{ kindLabel }}</h2>
      <p class="noid__sub">这个链接缺少 {{ kindLabel }} id。你可以从下面的{{ kindLabel }}里进入，或回到{{ scopeLabel }}挑选。</p>
      <div v-if="options.length" class="noid__list">
        <LnBtn
          v-for="o in options"
          :key="o.id"
          class="noid__item"
          variant="ghost"
          :data-testid="'combo-noid-' + o.id"
          @click="$emit('open', o)"
        >
          <LnIcon :name="icon" :size="15" />
          <span class="noid__name">{{ o.name }}</span>
          <span class="noid__count">{{ o.count }} 项</span>
        </LnBtn>
      </div>
      <p v-else class="noid__empty">还没有可进入的{{ kindLabel }}。先去文件浏览里{{ kindLabel === '收藏夹' ? '收藏或新建收藏夹' : '加入合集' }}吧。</p>
      <LnBtn variant="tonal" size="sm" icon="arrow-right" data-testid="combo-noid-goscope" @click="$emit('goscope')">
        前往{{ scopeLabel }}
      </LnBtn>
    </div>
  </div>
</template>

<style scoped>
.noid { display: grid; place-items: center; padding: var(--sp-8) var(--sp-4); }
.noid__card {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--sp-3);
  width: 100%;
  max-width: 420px;
  padding: var(--sp-6);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  background: var(--l-surface);
  text-align: center;
}
.noid__ic {
  display: grid;
  place-items: center;
  width: 52px;
  height: 52px;
  border-radius: var(--radius-md);
  background: var(--l-primary); /* fallback: color-mix 不支持时 */
  background: var(--l-primary);  background: color-mix(in srgb, var(--l-primary) 14%, transparent);
  color: var(--l-primary);
}
.noid__title { margin: 0; font-size: var(--fs-lg); font-weight: 700; color: var(--l-text); }
.noid__sub { margin: 0; font-size: var(--fs-sm); color: var(--l-text-dim); line-height: 1.6; }
.noid__list {
  display: flex;
  flex-direction: column;
  gap: var(--sp-1);
  width: 100%;
  max-height: 220px;
  overflow: auto;
  margin-top: var(--sp-1);
}
.noid__item {
  display: flex;
  align-items: center;
  gap: var(--sp-2);
  width: 100%;
  min-height: var(--icon-hit);
  padding: 0 var(--sp-3);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-sm);
  background: var(--l-surface-high);
  color: var(--l-text);
  font-size: var(--fs-sm);
  text-align: left;
  cursor: pointer;
  transition: border-color var(--dur-fast) var(--ease);
}
.noid__item:hover { border-color: var(--l-primary); }
.noid__item .ln-ic { color: var(--l-primary); flex: none; }
.noid__name { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.noid__count { flex: none; font-size: var(--fs-caption); color: var(--l-text-dim); }
.noid__empty { margin: 0; font-size: var(--fs-caption); color: var(--l-text-dim); }
@media (max-width: 720px) {
  .noid__card { padding: var(--sp-5) var(--sp-4); }
}
</style>
