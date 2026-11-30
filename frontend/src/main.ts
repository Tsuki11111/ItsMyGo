import { createApp } from 'vue'
import { createPinia } from 'pinia'
import ElementPlus from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'

import 'element-plus/dist/index.css'
// 必须放在 element-plus 之后 —— 靠它覆盖 Element 的 CSS 变量
import './styles/theme.css'

import App from './App.vue'
import EmptyState from './components/EmptyState.vue'
import router from './router'
import { permission } from './directives/permission'

createApp(App)
  .use(createPinia())
  .use(router)
  .use(ElementPlus, { locale: zhCn })
  .component('EmptyState', EmptyState)
  .directive('permission', permission)
  .mount('#app')
