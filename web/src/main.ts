import { createApp } from 'vue'
import { createPinia } from 'pinia'
import App from './App.vue'
import { router } from './router'
import { useAuthStore } from './stores/auth'
import { useUiStore } from './stores/ui'
import './styles/tokens.css'
import './styles/base.css'
import './styles/popover.css'
import './styles/effects.css'

const app = createApp(App)
const pinia = createPinia()
app.use(pinia)

// 鉴权桥 + 主题初始化(必须在挂载前,保证首帧就是正确主题)
useAuthStore().wire()
useUiStore().init()

app.use(router)
app.mount('#app')
