<script setup lang="ts">
// 「传输与任务」页:把右下角任务中心的面板搬成全页入口(同一个组件、同一份状态)。
// 任务真源在服务端 (/api/tasks),这里只做布局与说明,不复制任务逻辑。
import TaskCenter from '@/components/taskcenter/TaskCenter.vue'
</script>

<template>
  <div class="tasks-page">
    <div class="tasks-page__head">
      <div>
        <h1 class="tasks-page__title">传输与任务</h1>
        <p class="tasks-page__sub">
          上传 / 下载 / 照片备份 / 后台作业统一在这里管理;关掉页面任务照常在服务端继续。
        </p>
      </div>
    </div>
    <div class="tasks-page__body">
      <TaskCenter inline />
    </div>
  </div>
</template>

<style scoped>
.tasks-page { display: flex; flex-direction: column; gap: var(--sp-4); min-height: 0; }
.tasks-page__title { margin: 0; font-size: var(--fs-xl); font-weight: 650; }
.tasks-page__sub { margin: 4px 0 0; color: var(--l-text-dim); font-size: var(--fs-caption); }
/* TaskCenter 自带卡片外壳与滚动区,这里只限制最大高度,避免长列表把页面撑爆。 */
.tasks-page__body { max-height: calc(100vh - 200px); display: flex; }
.tasks-page__body > :deep(*) { flex: 1; min-height: 0; }
</style>
