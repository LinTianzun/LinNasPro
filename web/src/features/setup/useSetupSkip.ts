// 「稍后再说」的接线:把纯逻辑(skipSetup)接到路由 / auth store / toast 上。
// 失败时不跳转,留在向导页并同时给 toast 与页内错误条;请求进行中禁止重复触发。

import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { toast } from '@/stores/toast'
import { skipSetup } from './setupSkip'

export function useSetupSkip() {
  const router = useRouter()
  const auth = useAuthStore()

  /** 请求进行中:按钮显示 loading 并禁用,防重复点击。 */
  const skipping = ref(false)
  /** 页内错误条文案(失败时保留在向导页)。 */
  const skipErr = ref('')

  async function skip() {
    if (skipping.value) return
    skipErr.value = ''
    skipping.value = true
    try {
      await skipSetup({
        completeSetup: () => auth.completeSetup(),
        onSuccess: () => {
          void router.replace('/overview')
        },
        onError: (message) => {
          skipErr.value = message
          toast(message, 'err')
        },
      })
    } finally {
      skipping.value = false
    }
  }

  return { skipping, skipErr, skip }
}
