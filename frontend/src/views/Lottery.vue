<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Present, Ticket, Trophy } from '@element-plus/icons-vue'
import LotteryWheel from '@/components/lottery/LotteryWheel.vue'
import lotteryMascot from '@/assets/lottery-mascot.webp'
import {
  drawLottery,
  fetchLotteryPrizes,
  fetchMyLotteryRecord,
} from '@/api/lottery'
import { fetchActivity } from '@/api/activity'
import { useUserStore } from '@/stores/user'
import type {
  ActivityView,
  LotteryDrawResponse,
  LotteryMyRecordView,
  LotteryPrizePublicView,
} from '@/api/types'
import { computeSpinRotation, formatCountdown, resolveLotteryState } from '@/utils/lotteryState'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const activityId = Number(route.params.activityId)

const activity = ref<ActivityView | null>(null)
const prizes = ref<LotteryPrizePublicView[]>([])
const record = ref<LotteryMyRecordView | null>(null)
const loading = ref(true)
const drawing = ref(false)
const now = ref(Date.now())
const result = ref<LotteryDrawResponse | null>(null)
const resultVisible = ref(false)

const rotation = ref(0)
const spinning = ref(false)
const pendingResult = ref<LotteryDrawResponse | null>(null)
let ticker: number | undefined
let spinTimer: number | undefined

const state = computed(() => resolveLotteryState(
  activity.value,
  record.value,
  now.value,
  drawing.value,
))

const pageStyle = computed(() => ({
  '--activity-color': activity.value?.primaryColor || '#b23b63',
}))

const statusText = computed(() => {
  if (!activity.value) return ''
  if (state.value === 'NOT_STARTED') return '未开始'
  if (state.value === 'ENDED') return '已结束'
  return activity.value.statusLabel
})

const countdownLabel = computed(() => state.value === 'NOT_STARTED' ? '距离开始' : '距离结束')

const countdownText = computed(() => {
  const current = activity.value
  if (!current) return ''
  if (state.value === 'NOT_STARTED') {
    return formatCountdown((new Date(current.startAt).getTime() - now.value) / 1000)
  }
  // 无限期活动没有结束时间，不显示结束倒计时
  if (!current.endAt) return ''
  if (state.value === 'CAN_DRAW' || state.value === 'DRAWING') {
    return formatCountdown((new Date(current.endAt).getTime() - now.value) / 1000)
  }
  return ''
})

const hubLabel = computed(() => {
  if (state.value === 'DRAWN') return '已抽奖'
  if (state.value === 'NOT_STARTED') return '未开始'
  if (state.value === 'ENDED') return '已结束'
  if (state.value === 'DRAWING') return '抽奖中'
  // 基础机会已用、还有签到宝箱发的额外次数
  if (record.value?.drawn) return '再抽一次'
  return userStore.isLoggedIn ? '抽奖' : '登录抽奖'
})

const hubDisabled = computed(() => state.value !== 'CAN_DRAW')

/** 奖盘最后固定有一个「谢谢参与」扇区；后端返回 THANKS 时转到这里 */
const wheelItems = computed(() => {
  const items = prizes.value.map((prize) => ({
    key: String(prize.id),
    name: prize.name,
    image: prize.image || '',
    soldOut: prize.remainingStock <= 0,
    thanks: false,
    remainingStock: prize.remainingStock,
  }))
  items.push({
    key: 'thanks',
    name: '谢谢参与',
    image: '',
    soldOut: false,
    thanks: true,
    remainingStock: 0,
  })
  return items
})

async function load() {
  loading.value = true
  try {
    if (!Number.isFinite(activityId) || activityId <= 0) {
      activity.value = null
      return
    }
    activity.value = await fetchActivity(activityId)
    if (activity.value.type !== 'LOTTERY') {
      ElMessage.warning('该活动不是抽奖活动')
      router.replace('/activities')
      return
    }
    prizes.value = await fetchLotteryPrizes(activityId)
    if (userStore.isLoggedIn) {
      try {
        record.value = await fetchMyLotteryRecord(activityId)
      } catch {
        // 记录拉取失败不阻断奖池展示；抽奖时会再次校验
        record.value = null
      }
    } else {
      record.value = null
    }
  } catch {
    activity.value = null
  } finally {
    loading.value = false
  }
}

async function refreshPrizes() {
  if (!activity.value) return
  try {
    prizes.value = await fetchLotteryPrizes(activity.value.id)
  } catch {
    // 库存刷新失败不影响已出的抽奖结果
  }
}

async function refreshRecord() {
  if (!activity.value || !userStore.isLoggedIn) return
  try {
    record.value = await fetchMyLotteryRecord(activity.value.id)
  } catch {
    // 网络异常时保留原状态
  }
}

function spinTo(response: LotteryDrawResponse) {
  const items = wheelItems.value
  const index = response.prizeId === null
    ? items.length - 1
    : items.findIndex((item) => item.key === String(response.prizeId))
  const targetIndex = index >= 0 ? index : items.length - 1

  rotation.value = computeSpinRotation(rotation.value, targetIndex, items.length)
  spinning.value = true
  if (spinTimer !== undefined) {
    window.clearTimeout(spinTimer)
  }
  // transitionend 在正常情况下触发；这里兜底避免极少数环境不触发导致按钮永久禁用
  spinTimer = window.setTimeout(finishSpin, 5200)
}

function finishSpin() {
  if (!spinning.value) return
  spinning.value = false
  drawing.value = false
  if (spinTimer !== undefined) {
    window.clearTimeout(spinTimer)
    spinTimer = undefined
  }

  const response = pendingResult.value
  if (!response) return
  const previousExtra = record.value?.extraChances ?? 0
  record.value = {
    drawn: true,
    result: response.result,
    prizeId: response.prizeId,
    prizeName: response.prizeName,
    prizeType: response.prizeType,
    prizeCode: response.prizeCode,
    drawnAt: new Date().toISOString(),
    // 已经抽过基础机会说明这次消耗了一次额外次数；先本地扣减，再以服务端为准
    extraChances: previousExtra > 0 ? previousExtra - 1 : previousExtra,
  }
  result.value = response
  resultVisible.value = true
  pendingResult.value = null
  void refreshPrizes()
  void refreshRecord()
}

function onSpinEnd(event: TransitionEvent) {
  if (event.propertyName !== 'transform') return
  finishSpin()
}

function goFulfill() {
  resultVisible.value = false
  router.push(result.value?.prizeType === 'COUPON' ? '/user/coupons' : '/user/prizes')
}

async function onDraw() {
  if (!activity.value) return
  if (!userStore.isLoggedIn) {
    ElMessage.warning('请先登录')
    router.push({ path: '/login', query: { redirect: route.fullPath } })
    return
  }
  if (state.value !== 'CAN_DRAW') return

  drawing.value = true
  try {
    const response = await drawLottery(activity.value.id)
    pendingResult.value = response
    spinTo(response)
  } catch {
    // 响应可能在中途丢失：后端是幂等的，重新拉一次记录确认真实结果
    drawing.value = false
    await refreshRecord()
    await refreshPrizes()
  }
}

onMounted(async () => {
  await load()
  ticker = window.setInterval(() => {
    now.value = Date.now()
  }, 1000)
})

onBeforeUnmount(() => {
  if (ticker !== undefined) {
    window.clearInterval(ticker)
  }
  if (spinTimer !== undefined) {
    window.clearTimeout(spinTimer)
  }
})
</script>

<template>
  <div v-loading="loading" class="lottery-page" :style="pageStyle">
    <template v-if="activity">
      <section class="hero">
        <div class="hero-main">
          <p class="eyebrow">LUCKY DRAW</p>
          <h1 class="hero-title">{{ activity.name }}</h1>
          <div class="hero-meta">
            <span class="status-tag">{{ statusText }}</span>
            <span v-if="countdownText" class="countdown">
              {{ countdownLabel }} {{ countdownText }}
            </span>
          </div>
          <p class="rules">每人每天 1 次免费机会 · 签到宝箱可得额外次数 · 奖品抽完即止</p>
        </div>
        <img class="hero-mascot" :src="lotteryMascot" alt="抽奖小助手" />
      </section>

      <section class="wheel-section">
        <LotteryWheel
          :items="wheelItems"
          :rotation="rotation"
          :spinning="spinning"
          :hub-label="hubLabel"
          :hub-disabled="hubDisabled"
          @draw="onDraw"
          @spin-end="onSpinEnd"
        />

        <p
          v-if="userStore.isLoggedIn && (record?.extraChances ?? 0) > 0"
          class="extra-chances"
        >
          <el-icon><Ticket /></el-icon>
          额外抽奖次数 <b>{{ record?.extraChances }}</b> 次
          <RouterLink to="/checkin" class="extra-link">去签到攒次数</RouterLink>
        </p>

        <div class="wheel-legend">
          <div
            v-for="item in wheelItems"
            :key="item.key"
            class="legend-item"
            :class="{ soldOut: item.soldOut, thanks: item.thanks }"
          >
            <span class="legend-thumb">
              <img v-if="item.image && !item.thanks" :src="item.image" :alt="item.name" />
              <el-icon v-else-if="item.thanks"><Present /></el-icon>
              <el-icon v-else><Ticket /></el-icon>
            </span>
            <span class="legend-name">{{ item.name }}</span>
            <span v-if="!item.thanks" class="legend-stock">
              {{ item.soldOut ? '已抽完' : `剩 ${item.remainingStock}` }}
            </span>
          </div>
        </div>
      </section>

      <section v-if="record?.drawn" class="record-section">
        <div class="record-card" :class="{ win: record?.result === 'WIN' }">
          <el-icon class="record-icon">
            <Trophy v-if="record?.result === 'WIN'" />
            <Present v-else />
          </el-icon>
          <div class="record-main">
            <p class="record-title">
              {{ record?.result === 'WIN' ? '恭喜中奖' : '谢谢参与' }}
            </p>
            <p v-if="record?.result === 'WIN'" class="record-detail">
              {{ record?.prizeName }} · <code>{{ record?.prizeCode }}</code>
            </p>
            <p v-if="record?.result === 'WIN'" class="record-fulfill">
              {{
                record?.prizeType === 'COUPON'
                  ? '优惠券已发放，可在「我的优惠券」使用'
                  : '实物奖品请到「我的奖品」填写收货地址'
              }}
              <router-link :to="record?.prizeType === 'COUPON' ? '/user/coupons' : '/user/prizes'">
                去查看
              </router-link>
            </p>
            <p v-if="record?.result !== 'WIN'" class="record-detail">
              这次没有抽中{{ (record?.extraChances ?? 0) > 0 ? '，还有额外机会可以继续抽' : '，机会已使用' }}
            </p>
          </div>
        </div>
      </section>
    </template>

    <EmptyState v-if="!loading && !activity" description="活动不存在或已下线">
      <el-button type="primary" @click="router.push('/activities')">返回活动中心</el-button>
    </EmptyState>

    <el-dialog
      v-model="resultVisible"
      width="380px"
      align-center
      :show-close="false"
      :close-on-click-modal="false"
    >
      <div class="result">
        <el-icon class="result-icon">
          <Trophy v-if="result?.result === 'WIN'" />
          <Present v-else />
        </el-icon>
        <h2 class="result-title">
          {{ result?.result === 'WIN' ? '恭喜中奖' : '谢谢参与' }}
        </h2>
        <template v-if="result?.result === 'WIN'">
          <p class="result-prize">{{ result.prizeName }}</p>
          <p class="result-code">{{ result.prizeCode }}</p>
          <p class="result-fulfill">
            {{
              result.prizeType === 'COUPON'
                ? '优惠券已自动放入「我的优惠券」'
                : '实物奖品请在「我的奖品」填写收货地址'
            }}
          </p>
        </template>
        <p class="result-message">{{ result?.message }}</p>
        <button
          v-if="result?.result === 'WIN'"
          type="button"
          class="result-btn"
          @click="goFulfill"
        >
          {{ result.prizeType === 'COUPON' ? '去我的优惠券' : '去填写收货地址' }}
        </button>
        <button type="button" class="result-btn ghost" @click="resultVisible = false">知道了</button>
      </div>
    </el-dialog>
  </div>
</template>

<style scoped>
.lottery-page {
  max-width: 960px;
  margin: 0 auto;
  padding-bottom: 20px;
  min-height: 240px;
}

.hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 28px 30px;
  background: linear-gradient(
    135deg,
    color-mix(in srgb, var(--activity-color) 12%, #fff),
    #fff
  );
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
}

.eyebrow {
  margin: 0;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.18em;
  color: var(--activity-color);
}

.hero-title {
  margin: 8px 0 12px;
  font-size: 26px;
  font-weight: 700;
  color: var(--c-text);
}

.hero-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}

.status-tag {
  padding: 3px 10px;
  font-size: 12px;
  color: var(--activity-color);
  background: color-mix(in srgb, var(--activity-color) 14%, #fff);
  border-radius: var(--radius-pill);
}

.countdown {
  font-size: 12px;
  color: var(--c-text-2);
  font-variant-numeric: tabular-nums;
}

.rules {
  margin: 12px 0 0;
  font-size: 12px;
  color: var(--c-text-3);
}

.hero-icon {
  flex: none;
  font-size: 64px;
  color: var(--c-pink);
  opacity: 0.8;
}

.hero-mascot {
  flex: none;
  align-self: flex-end;
  width: 128px;
  height: auto;
  margin: -6px -4px -20px 0;
  /* 图片自带白色背景：multiply 让它在浅粉/白色 Hero 上像透明底一样融进去 */
  mix-blend-mode: multiply;
  pointer-events: none;
  user-select: none;
}

.wheel-section {
  margin-top: 20px;
  padding: 28px 20px 22px;
  background: var(--c-card);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
}

.extra-chances {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  margin: 18px 0 0;
  font-size: 13px;
  color: var(--c-text-2);
}

.extra-chances b {
  color: var(--c-pink);
}

.extra-link {
  margin-left: 8px;
  font-size: 12px;
  color: var(--c-pink);
  text-decoration: none;
}

.extra-link:hover {
  text-decoration: underline;
}

.wheel-legend {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 10px 14px;
  margin-top: 26px;
}

.legend-item {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 12px;
  color: var(--c-text-2);
}

.legend-item.soldOut {
  opacity: 0.5;
}

.legend-thumb {
  width: 28px;
  height: 28px;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  color: var(--c-pink);
  background: var(--c-pink-tint);
  border-radius: 50%;
}

.legend-thumb img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.legend-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  color: var(--c-text);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.legend-item.thanks .legend-name {
  color: var(--c-text-3);
}

.legend-stock {
  flex: none;
  color: var(--c-text-3);
}

.record-section {
  margin-top: 20px;
  text-align: center;
}

.record-card {
  display: flex;
  align-items: center;
  gap: 14px;
  max-width: 520px;
  margin: 0 auto;
  padding: 18px 22px;
  text-align: left;
  background: var(--c-card);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
}

.record-card.win {
  background: var(--c-pink-tint);
}

.record-icon {
  flex: none;
  font-size: 32px;
  color: var(--c-pink);
}

.record-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
}

.record-detail {
  margin: 5px 0 0;
  font-size: 13px;
  color: var(--c-text-2);
}

.record-detail code {
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
  color: var(--c-pink);
}

.record-fulfill {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--c-text-3);
}

.record-fulfill a {
  color: var(--c-pink);
}

.result {
  padding: 4px 6px 2px;
  text-align: center;
}

.result-icon {
  font-size: 56px;
  color: var(--c-pink);
}

.result-title {
  margin: 8px 0;
  font-size: 20px;
  color: var(--c-text);
}

.result-prize {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--c-text);
}

.result-code {
  margin: 8px 0 0;
  font-family: ui-monospace, 'SF Mono', Consolas, monospace;
  font-size: 13px;
  color: var(--c-pink);
}

.result-message {
  margin: 12px 0 18px;
  font-size: 13px;
  color: var(--c-text-2);
}

.result-fulfill {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--c-text-3);
}

.result-btn {
  width: 100%;
  padding: 11px 0;
  font-family: inherit;
  font-size: 14px;
  color: #fff;
  background: var(--c-pink);
  border: none;
  border-radius: var(--radius-btn);
  cursor: pointer;
}

.result-btn + .result-btn {
  margin-top: 8px;
}

.result-btn.ghost {
  color: var(--c-text-2);
  background: #fff;
  border: 1px solid var(--el-border-color);
}

@media (max-width: 720px) {
  .hero {
    padding: 22px 20px;
  }

  .hero-title {
    font-size: 22px;
  }

  .hero-icon {
    display: none;
  }

  .hero-mascot {
    width: 86px;
    margin-bottom: -12px;
  }

  .wheel-legend {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 420px) {
  .wheel-legend {
    grid-template-columns: 1fr;
  }
}
</style>
