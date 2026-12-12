<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { BellFilled } from '@element-plus/icons-vue'
import { fetchNotifications, markNotificationRead } from '@/api/notifications'
import type { NotificationView } from '@/api/types'
import { useUserStore } from '@/stores/user'

/**
 * 商家 / 管理员全局催办提示条。
 *
 * 数据源就是平台通知（notifications），不新增库表：
 * - 只展示最新一条未读的 URGE_SHIPMENT / URGE_REFUND；
 * - 从通知创建时间起最多存在 60 秒，过期自动消失，历史通知不补弹；
 * - 点击标记已读并跳转对应订单页。
 */
const NOTICE_WINDOW_MS = 60_000
const POLL_MS = 10_000
const URGE_TYPES = new Set(['URGE_SHIPMENT', 'URGE_REFUND'])

const router = useRouter()
const userStore = useUserStore()
const notice = ref<NotificationView | null>(null)
/** 已经展示过的最大通知 id：避免当前这条被读掉后，又把更旧的通知弹出来 */
let lastShownId = 0
let pollTimer: number | undefined
let expireTimer: number | undefined

function clearNotice() {
  notice.value = null
  if (expireTimer !== undefined) {
    window.clearTimeout(expireTimer)
    expireTimer = undefined
  }
}

function showNotice(item: NotificationView) {
  if (notice.value?.id === item.id) return
  clearNotice()
  notice.value = item
  lastShownId = item.id
  const createdAt = Date.parse(item.createdAt)
  const remaining = Number.isNaN(createdAt)
    ? NOTICE_WINDOW_MS
    : createdAt + NOTICE_WINDOW_MS - Date.now()
  // 即使服务端与浏览器时钟有偏差，单次展示也不超过 60 秒
  expireTimer = window.setTimeout(clearNotice,
    Math.min(NOTICE_WINDOW_MS, Math.max(0, remaining)))
}

function resolveLink(link: string): string {
  // 平台自营店的商家侧通知历史上可能存成 /merchant/**，管理员点进去会被守卫拦截
  if (userStore.isAdmin && link.startsWith('/merchant')) {
    return '/admin' + link.slice('/merchant'.length)
  }
  return link
}

async function poll() {
  if (!userStore.isLoggedIn || (!userStore.isMerchant && !userStore.isAdmin)) {
    clearNotice()
    return
  }
  try {
    // 每 10 秒轮询一次，失败静默（silent），保留当前提示等下一轮
    const view = await fetchNotifications(50, true)
    // 当前提示已被别处读掉（或不再返回）就收起
    if (notice.value) {
      const current = view.items.find((item) => item.id === notice.value?.id)
      if (!current || current.read) clearNotice()
    }
    const now = Date.now()
    // 通知按创建时间倒序返回，第一条就是最新一条；只认 60 秒窗口内的未读催办
    const latest = view.items.find((item) => URGE_TYPES.has(item.type)
      && !item.read
      && now - Date.parse(item.createdAt) < NOTICE_WINDOW_MS)
    if (!latest) {
      // 窗口内已经没有可展示的催办；后台标签页的定时器可能被节流，这里兜底收起
      clearNotice()
      return
    }
    if (latest.id <= lastShownId) return
    showNotice(latest)
  } catch {
    // 轮询静默失败；保留当前提示，等下一轮
  }
}

async function openNotice() {
  const item = notice.value
  if (!item) return
  clearNotice()
  try {
    await markNotificationRead(item.id)
  } catch {
    // 已读失败不挡跳转
  }
  const link = resolveLink(item.link)
  if (link) void router.push(link)
}

function closeNotice() {
  if (notice.value) lastShownId = Math.max(lastShownId, notice.value.id)
  clearNotice()
}

function onVisibilityChange() {
  if (document.visibilityState === 'visible') void poll()
}

watch(
  () => userStore.isLoggedIn,
  (loggedIn) => {
    if (loggedIn) {
      void poll()
    } else {
      lastShownId = 0
      clearNotice()
    }
  },
)

onMounted(() => {
  void poll()
  pollTimer = window.setInterval(() => {
    if (document.visibilityState === 'visible') void poll()
  }, POLL_MS)
  document.addEventListener('visibilitychange', onVisibilityChange)
})

onBeforeUnmount(() => {
  if (pollTimer !== undefined) {
    window.clearInterval(pollTimer)
    pollTimer = undefined
  }
  clearNotice()
  document.removeEventListener('visibilitychange', onVisibilityChange)
})
</script>

<template>
  <transition name="urge-slide">
    <div
      v-if="notice"
      class="urge-banner"
      role="status"
      aria-live="polite"
      @click="openNotice"
    >
      <span class="urge-icon">
        <el-icon :size="20"><BellFilled /></el-icon>
      </span>
      <div class="urge-body">
        <div class="urge-title">{{ notice.title }}</div>
        <div class="urge-content">{{ notice.content }}</div>
      </div>
      <span class="urge-go">查看订单</span>
      <button class="urge-close" type="button" aria-label="关闭提示" @click.stop="closeNotice">
        ×
      </button>
    </div>
  </transition>
</template>

<style scoped>
.urge-banner {
  position: fixed;
  top: 14px;
  left: 50%;
  z-index: 3000;
  display: flex;
  align-items: center;
  gap: 12px;
  width: min(760px, calc(100vw - 32px));
  padding: 12px 16px;
  border-radius: 14px;
  background: linear-gradient(135deg, #ff7a45 0%, #f53f3f 55%, #d92b2b 100%);
  color: #fff;
  box-shadow: 0 12px 32px rgba(217, 43, 43, 0.35);
  cursor: pointer;
  transform: translateX(-50%);
  animation: urge-pulse 1.8s ease-in-out infinite;
}

.urge-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 50%;
  background: rgba(255, 255, 255, 0.2);
}

.urge-body {
  flex: 1;
  min-width: 0;
}

.urge-title {
  font-size: 14px;
  font-weight: 700;
  line-height: 1.3;
}

.urge-content {
  margin-top: 2px;
  overflow: hidden;
  font-size: 12px;
  line-height: 1.5;
  text-overflow: ellipsis;
  white-space: nowrap;
  opacity: 0.92;
}

.urge-go {
  flex: none;
  padding: 4px 10px;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.18);
  font-size: 12px;
  font-weight: 600;
}

.urge-close {
  flex: none;
  width: 24px;
  height: 24px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: transparent;
  color: #fff;
  font-size: 18px;
  line-height: 1;
  cursor: pointer;
  opacity: 0.75;
}

.urge-close:hover {
  background: rgba(255, 255, 255, 0.16);
  opacity: 1;
}

.urge-slide-enter-active,
.urge-slide-leave-active {
  transition: opacity 0.22s ease, transform 0.22s ease;
}

.urge-slide-enter-from,
.urge-slide-leave-to {
  opacity: 0;
  transform: translate(-50%, -16px);
}

@keyframes urge-pulse {
  0%,
  100% {
    box-shadow: 0 12px 32px rgba(217, 43, 43, 0.35);
  }
  50% {
    box-shadow: 0 12px 32px rgba(217, 43, 43, 0.6);
  }
}

@media (prefers-reduced-motion: reduce) {
  .urge-banner {
    animation: none;
  }
}

@media (max-width: 640px) {
  .urge-banner {
    top: 8px;
    width: calc(100vw - 16px);
    padding: 10px 12px;
  }

  .urge-content {
    white-space: normal;
  }

  .urge-go {
    display: none;
  }
}
</style>
