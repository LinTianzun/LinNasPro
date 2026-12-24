<script setup lang="ts">
// 卡片容器:surface 底 + radius-lg + 1px outline 描边 + 一级纵深。
// interactive 变体用于整卡可点击的场景:hover 抬升 2px 并加深阴影。
withDefaults(
  defineProps<{ pad?: boolean; interactive?: boolean; elevation?: 1 | 2 | 3; selected?: boolean }>(),
  {
    pad: true,
    interactive: false,
    elevation: 1,
    selected: false,
  },
)
</script>

<template>
  <section
    class="ln-card"
    :class="[
      `ln-card--e${elevation}`,
      { 'ln-card--pad': pad, 'ln-card--interactive': interactive, 'ln-card--selected': selected },
    ]"
  >
    <slot />
  </section>
</template>

<style scoped>
.ln-card {
  position: relative;
  background: var(--l-surface);
  border: var(--stroke) solid var(--l-outline);
  border-radius: var(--radius-lg);
  box-shadow: var(--card-shadow);
  transition: box-shadow var(--dur) var(--ease), transform var(--dur) var(--ease-out-expo),
    border-color var(--dur) var(--ease);
}
/* 渐变描边:用 mask 只留 1px 边框层,不引入外发光 */
.ln-card::before {
  content: '';
  position: absolute;
  inset: 0;
  border-radius: inherit;
  padding: 1px;
  pointer-events: none;
  opacity: 0;
  transition: opacity var(--dur) var(--ease);
  background: linear-gradient(
    135deg,
    color-mix(in srgb, var(--l-primary) 75%, transparent),
    color-mix(in srgb, var(--l-primary) 10%, transparent) 46%,
    color-mix(in srgb, var(--l-primary) 45%, transparent)
  );
  -webkit-mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
  -webkit-mask-composite: xor;
  mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0);
  mask-composite: exclude;
}
.ln-card--interactive:hover::before,
.ln-card--selected::before { opacity: 1; }
@media (prefers-reduced-motion: reduce) {
  .ln-card::before { transition: none; }
}
.ln-card--e1 { box-shadow: var(--sh-1); }
.ln-card--e2 { box-shadow: var(--sh-2); }
.ln-card--e3 { box-shadow: var(--sh-3); }
.ln-card--pad { padding: var(--sp-5); }
.ln-card--interactive { cursor: pointer; }
.ln-card--interactive:hover {
  transform: translateY(-2px);
  box-shadow: var(--sh-2);
  border-color: var(--l-primary);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 42%, var(--l-outline));
}
.ln-card--interactive:active { transform: translateY(0); box-shadow: var(--sh-1); }
@media (prefers-reduced-motion: reduce) {
  .ln-card--interactive:hover, .ln-card--interactive:active { transform: none; }
}
</style>
