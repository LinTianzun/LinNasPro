// 上传中心:Pinia 包裹 UploadEngine,提供响应式任务列表与整窗拖入入口。
// 引擎实例放在模块级(非响应式),任务列表放 store(响应式)。
import { defineStore } from 'pinia'
import { UploadEngine, type UploadTaskView } from '@/lib/uploader'

let engine: UploadEngine | null = null

function getEngine(): UploadEngine {
  if (!engine) {
    engine = new UploadEngine(() => {
      useUploadStore().tasks = engine!.snapshot()
    })
  }
  return engine
}

export const useUploadStore = defineStore('upload', {
  state: () => ({
    tasks: [] as UploadTaskView[],
    /** 上传面板是否展开 */
    panelOpen: false,
    /** 拖入文件覆盖层 */
    dropActive: false,
  }),
  getters: {
    activeTasks: (s) => s.tasks.filter((t) => t.status === 'pending' || t.status === 'uploading' || t.status === 'paused'),
    finishedCount: (s) => s.tasks.filter((t) => t.status === 'done').length,
    errorCount: (s) => s.tasks.filter((t) => t.status === 'error').length,
    hasActivity: (s) => s.tasks.some((t) => t.status === 'uploading' || t.status === 'pending' || t.status === 'paused'),
  },
  actions: {
    sync() {
      this.tasks = getEngine().snapshot()
    },
    addFiles(files: File[] | FileList, dir: string): number {
      const ids = getEngine().add(files, dir)
      this.sync()
      this.panelOpen = true
      return ids.length
    },
    pause(id: string) {
      getEngine().pause(id)
      this.sync()
    },
    resume(id: string) {
      getEngine().resume(id)
      this.sync()
    },
    cancel(id: string) {
      getEngine().cancel(id)
      this.sync()
    },
    pauseAll() {
      getEngine().pauseAll()
      this.sync()
    },
    clearFinished() {
      getEngine().clearFinished()
      this.sync()
    },
    setDrop(active: boolean) {
      this.dropActive = active
    },
  },
})
