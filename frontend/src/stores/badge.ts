import { ref } from 'vue'
import { defineStore } from 'pinia'
import { fetchBadges } from '@/api/badge'
import { fetchCouponCenter } from '@/api/coupon'
import { fetchCartCount } from '@/api/cart'
import { getToken } from '@/api/http'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'
import type { CartView, CouponView } from '@/api/types'

/**
 * 顶栏角标：可领券数量 + 购物车商品总数 + 消息未读数。
 *
 * 角标只是计数：显示当前未读/可领/在购物车的数量，不做任何过期或自动清零。
 * 不再为消息单独建全局 SSE：SSE 只在实际聊天页可见时连接（stores/chat.ts），
 * 避免多标签占满浏览器连接池；其余场景靠轮询，回到前台时立即补一次。
 */
export const useBadgeStore = defineStore('badge', () => {
  const claimableCoupons = ref(0)
  const cartCount = ref(0)

  let timer: number | undefined
  // 消息未读比购物车 / 可领券更敏感，单独用轻量接口轮得快一点
  let chatTimer: number | undefined

  async function refreshCoupons() {
    try {
      // 轮询调用，失败静默（silent）；保留上一次的值，下一轮自动恢复
      syncCoupons(await fetchCouponCenter(true))
    } catch {
      // 保留上一次的值
    }
  }

  /** 领券中心拿到的列表直接复用，省一次请求 */
  function syncCoupons(coupons: CouponView[]) {
    claimableCoupons.value = coupons.filter((item) => !item.claimed).length
  }

  async function refreshCart() {
    const user = useUserStore()
    if (!getToken() || !user.isLoggedIn) {
      cartCount.value = 0
      return
    }
    try {
      // 只取数量：轮询是最热的读路径，不需要整份购物车明细
      const view = await fetchCartCount()
      cartCount.value = view.count
    } catch {
      cartCount.value = 0
    }
  }

  /** 购物车页 / 加购响应本来就带整份购物车，直接同步，省一次请求 */
  function syncCart(view: CartView) {
    cartCount.value = view.items.reduce((sum, item) => sum + item.quantity, 0)
  }

  function resetAuth() {
    cartCount.value = 0
    // 登出后 claimed 标记消失，可领数量会变回「全部」
    void refreshCoupons()
  }

  /**
   * 一轮刷新：登录用户走聚合接口 `/api/badges` 一次拿齐三个角标；
   * 未登录只刷新可领券数量（领券中心匿名可看），购物车与消息保持 0。
   * 轮询接口都是静默失败，保留上一次的值，下一轮再试。
   */
  async function refreshAll() {
    const user = useUserStore()
    if (!getToken() || !user.isLoggedIn) {
      cartCount.value = 0
      await refreshCoupons()
      return
    }
    try {
      const badges = await fetchBadges()
      cartCount.value = badges.cartCount
      claimableCoupons.value = badges.claimableCoupons
      const chat = useChatStore()
      chat.setUnreadFor('CUSTOMER', badges.chat.customerUnread)
      chat.setUnreadFor('MERCHANT', badges.chat.merchantUnread)
    } catch {
      // 保留上一次的值，下一轮再试
    }
  }

  /** 轻量轮询：只拉消息未读，不重复查购物车与券 */
  async function refreshChatUnread() {
    const user = useUserStore()
    if (!getToken() || !user.isLoggedIn) return
    await useChatStore().refreshUnread()
  }

  /**
   * 回到前台 / 窗口重新获得焦点时立即补一轮，
   * 否则要等下一个定时器，用户会看到「消息页有未读、主页角标不动」。
   */
  function refreshOnVisible() {
    if (document.visibilityState === 'visible') {
      void refreshAll()
      void refreshChatUnread()
    }
  }

  function startPolling() {
    stopPolling()
    timer = window.setInterval(() => {
      // 后台标签页不轮询，回到前台由 refreshOnVisible 立即补
      if (document.visibilityState === 'visible') {
        void refreshAll()
      }
    }, 30_000)
    chatTimer = window.setInterval(() => {
      if (document.visibilityState === 'visible') {
        void refreshChatUnread()
      }
    }, 10_000)
    document.addEventListener('visibilitychange', refreshOnVisible)
    window.addEventListener('focus', refreshOnVisible)
  }

  function stopPolling() {
    if (timer !== undefined) {
      window.clearInterval(timer)
      timer = undefined
    }
    if (chatTimer !== undefined) {
      window.clearInterval(chatTimer)
      chatTimer = undefined
    }
    document.removeEventListener('visibilitychange', refreshOnVisible)
    window.removeEventListener('focus', refreshOnVisible)
  }

  return {
    claimableCoupons,
    cartCount,
    refreshCoupons,
    refreshCart,
    syncCoupons,
    syncCart,
    resetAuth,
    refreshAll,
    startPolling,
    stopPolling,
  }
})
