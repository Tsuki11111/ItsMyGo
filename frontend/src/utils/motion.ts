import { onBeforeUnmount, ref } from 'vue'

/**
 * 系统「减少动态效果」偏好（prefers-reduced-motion）。
 *
 * CSS 里的装饰动画由 theme.css 的全局规则统一停掉；
 * JS 驱动的自动播放（如首页轮播）需要读这个值手动关掉。
 */
export function usePrefersReducedMotion() {
  const query = window.matchMedia('(prefers-reduced-motion: reduce)')
  const reduced = ref(query.matches)
  const update = (event: MediaQueryListEvent) => {
    reduced.value = event.matches
  }
  query.addEventListener('change', update)
  onBeforeUnmount(() => query.removeEventListener('change', update))
  return reduced
}
