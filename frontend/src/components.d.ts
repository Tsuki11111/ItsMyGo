import type EmptyState from './components/EmptyState.vue'

/** 全局注册的组件（main.ts app.component），模板里免 import 直接用 */
declare module 'vue' {
  export interface GlobalComponents {
    EmptyState: typeof EmptyState
  }
}
