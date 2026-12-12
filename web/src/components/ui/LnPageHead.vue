<script setup lang="ts">
// 页面统一页头:面包屑 + 标题 + 副标题 + 右侧操作。
// 全站统一的"这一页是什么"的区域,新页面一律用它,别各自写一套。
import { useRouter } from 'vue-router'

export interface PageCrumb {
  label: string
  to?: string
}

const props = withDefaults(
  defineProps<{
    crumb?: PageCrumb[]
    title: string
    sub?: string
  }>(),
  { crumb: () => [], sub: '' },
)

const router = useRouter()
function go(c: PageCrumb) {
  if (c.to) void router.push(c.to)
}
</script>

<template>
  <header class="pgh">
    <div class="pgh__main">
      <nav v-if="props.crumb.length > 0" class="pgh__crumb" aria-label="面包屑">
        <template v-for="(c, i) in props.crumb" :key="`${c.label}-${i}`">
          <span v-if="i > 0" class="pgh__sep">›</span>
          <a v-if="c.to" class="pgh__link" href="javascript:void(0)" @click.prevent="go(c)">{{ c.label }}</a>
          <span v-else class="pgh__txt">{{ c.label }}</span>
        </template>
      </nav>
      <h1 class="pgh__h1">{{ props.title }}</h1>
      <p v-if="props.sub" class="pgh__sub">{{ props.sub }}</p>
      <slot name="meta" />
    </div>
    <div v-if="$slots.actions" class="pgh__acts">
      <slot name="actions" />
    </div>
  </header>
</template>

<style scoped>
.pgh {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--sp-4);
  flex-wrap: wrap;
}
.pgh__main { min-width: 0; }
.pgh__crumb {
  display: flex; align-items: center; gap: 6px;
  font-size: var(--fs-sm); color: var(--l-text-dim);
  margin-bottom: 6px;
}
.pgh__link { color: var(--l-text-dim); }
.pgh__link:hover { color: var(--l-primary); }
.pgh__sep { opacity: 0.6; }
.pgh__h1 {
  margin: 0;
  /* 页头是「这一页是什么」的第一眼,比正文标题高一档(24→27,紧凑主题跟着放大)。 */
  font-size: calc(var(--fs-2xl) + 3px);
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--l-text);
  line-height: 1.25;
}
.pgh__sub {
  margin: 6px 0 0;
  font-size: var(--fs-md);
  color: var(--l-text-dim);
  line-height: 1.6;
}
.pgh__acts { display: flex; align-items: center; gap: var(--sp-2); flex-wrap: wrap; }

@media (max-width: 720px) {
  .pgh__h1 { font-size: var(--fs-xl); }
}
</style>
