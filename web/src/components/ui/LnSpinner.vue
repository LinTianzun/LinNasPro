<script setup lang="ts">
// 加载指示器:四种语义
//  ring  环(默认,通用)
//  dots  三点呼吸(排队/上传中)
//  orbit 轨道(转码/索引这类后台任务)
//  bars  四柱(缓冲/读取)
withDefaults(defineProps<{ size?: number; variant?: 'ring' | 'dots' | 'orbit' | 'bars' }>(), {
  size: 22,
  variant: 'ring',
})
</script>

<template>
  <span
    class="ln-spinner"
    :class="`ln-spinner--${variant}`"
    :style="{ width: `${size}px`, height: `${size}px` }"
    role="status"
    aria-label="加载中"
  >
    <template v-if="variant === 'dots'">
      <i v-for="i in 3" :key="i" class="ln-spinner__dot" :style="{ animationDelay: `${(i - 1) * 0.16}s` }" />
    </template>
    <template v-else-if="variant === 'orbit'">
      <i class="ln-spinner__orbit-dot" />
    </template>
    <template v-else-if="variant === 'bars'">
      <i v-for="i in 4" :key="i" class="ln-spinner__bar" :style="{ animationDelay: `${(i - 1) * 0.12}s` }" />
    </template>
  </span>
</template>

<style scoped>
.ln-spinner {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  color: var(--l-primary);
}

/* 默认环 */
.ln-spinner:not(.ln-spinner--dots):not(.ln-spinner--orbit):not(.ln-spinner--bars) {
  border-radius: 50%;
  border: 2.5px solid var(--l-outline);
  border-top-color: var(--l-primary);
  animation: ln-rot 0.8s linear infinite;
}
@keyframes ln-rot {
  to { transform: rotate(360deg); }
}

/* 三点 */
.ln-spinner--dots { gap: 18%; }
.ln-spinner__dot {
  width: 20%;
  height: 20%;
  border-radius: 50%;
  background: currentColor;
  animation: ln-dot 1.05s var(--ease) infinite;
}
@keyframes ln-dot {
  0%, 100% { transform: translateY(0) scale(0.7); opacity: 0.45; }
  45% { transform: translateY(-38%) scale(1); opacity: 1; }
}

/* 轨道 */
.ln-spinner--orbit {
  position: relative;
  border-radius: 50%;
  border: 1.5px solid var(--l-outline);
  border-color: var(--l-outline);
  border-color: var(--l-primary);  border-color: color-mix(in srgb, var(--l-primary) 32%, transparent);
  animation: ln-rot 1.6s linear infinite;
}
.ln-spinner__orbit-dot {
  position: absolute;
  top: -2px;
  left: 50%;
  width: 26%;
  height: 26%;
  margin-left: -13%;
  border-radius: 50%;
  background: currentColor;
}

/* 四柱 */
.ln-spinner--bars { gap: 14%; }
.ln-spinner__bar {
  width: 16%;
  height: 100%;
  border-radius: var(--radius-pill);
  background: currentColor;
  transform-origin: center;
  animation: ln-bar 1.1s var(--ease) infinite;
}
@keyframes ln-bar {
  0%, 100% { transform: scaleY(0.35); opacity: 0.5; }
  50% { transform: scaleY(1); opacity: 1; }
}
</style>
