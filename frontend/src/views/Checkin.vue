<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Present, Ticket, Trophy } from '@element-plus/icons-vue'
import Chest from '@/components/checkin/Chest.vue'
import { fetchCheckinOverview, openCheckinChest, signInToday } from '@/api/checkin'
import { useUserStore } from '@/stores/user'
import type { CheckinChestView, CheckinOverviewView } from '@/api/types'
import { buildCalendar, energyFor, monthEnergyTotal } from '@/utils/checkin'

const router = useRouter()
const userStore = useUserStore()

const overview = ref<CheckinOverviewView | null>(null)
const loading = ref(true)
const signing = ref(false)
const now = ref(new Date())
const floatEnergy = ref<number | null>(null)

/** 宝箱在树上的五个悬挂点（按能量从低到高，从左到右） */
const SPOTS = [
  { left: '20%', top: '55%' },
  { left: '34%', top: '44%' },
  { left: '50%', top: '58%' },
  { left: '66%', top: '44%' },
  { left: '80%', top: '55%' },
]

/** 树冠上的金币点缀（百分比相对整棵树） */
const COINS = [
  { left: '22%', top: '26%' },
  { left: '38%', top: '15%' },
  { left: '56%', top: '22%' },
  { left: '72%', top: '14%' },
  { left: '79%', top: '34%' },
  { left: '47%', top: '39%' },
]

const year = computed(() => {
  if (overview.value) return Number(overview.value.month.slice(0, 4))
  return now.value.getFullYear()
})
const month = computed(() => {
  if (overview.value) return Number(overview.value.month.slice(5, 7))
  return now.value.getMonth() + 1
})
const monthLabel = computed(() => `${year.value} 年 ${month.value} 月`)
const calendarCells = computed(() => buildCalendar(year.value, month.value))
const signedSet = computed(() => new Set(overview.value?.signedDays ?? []))
const todayDay = computed(() => {
  const date = now.value
  return date.getFullYear() === year.value && date.getMonth() + 1 === month.value
    ? date.getDate()
    : 0
})
const totalEnergy = computed(() => monthEnergyTotal(year.value, month.value))
const monthProgress = computed(() => {
  const energy = overview.value?.energy ?? 0
  const target = nextThreshold.value || totalEnergy.value
  return target > 0 ? Math.min(100, Math.round((energy / target) * 100)) : 0
})
/** 下一个还没解锁的宝箱；都解锁后用最后一档做进度条上限 */
const nextChest = computed(() =>
  (overview.value?.chests ?? []).find((chest) => chest.state !== 'CLAIMED') ?? null,
)
const nextThreshold = computed(() => nextChest.value?.energyThreshold ?? 0)
const energyToNext = computed(() =>
  Math.max(0, nextThreshold.value - (overview.value?.energy ?? 0)),
)
const treeChests = computed(() =>
  (overview.value?.chests ?? []).map((chest, index) => ({
    chest,
    style: SPOTS[index % SPOTS.length],
    delay: `${index * 0.25}s`,
  })),
)
const hasClaimable = computed(() =>
  (overview.value?.chests ?? []).some((chest) => chest.state === 'CLAIMABLE'),
)

async function load() {
  loading.value = true
  try {
    overview.value = await fetchCheckinOverview()
  } catch {
    overview.value = null
  } finally {
    loading.value = false
  }
}

async function sign() {
  if (!overview.value || overview.value.signedToday || signing.value) return
  signing.value = true
  const gain = overview.value.todayEnergy
  try {
    overview.value = await signInToday()
    floatEnergy.value = gain
    window.setTimeout(() => { floatEnergy.value = null }, 1200)
    ElMessage.success(`签到成功，能量 +${gain}`)
  } finally {
    signing.value = false
  }
}

// ── 宝箱开启动画 ──────────────────────────────────────────────
/** idle → 树上摇晃 → 掉落到屏幕中央 → 玩家点击 → 开盖 → 奖励面板 */
type Phase = 'idle' | 'shaking' | 'falling' | 'landed' | 'opening' | 'reward'

const phase = ref<Phase>('idle')
const activeChest = ref<CheckinChestView | null>(null)
const shakeId = ref<number | null>(null)
const dropping = ref(false)
const flyStart = ref<{ x: number; y: number; size: number } | null>(null)
let timers: number[] = []

function later(run: () => void, ms: number) {
  timers.push(window.setTimeout(run, ms))
}

function clearTimers() {
  for (const timer of timers) {
    window.clearTimeout(timer)
  }
  timers = []
}

const chestEls = new Map<number, HTMLElement>()

function setChestRef(id: number, el: unknown) {
  if (el instanceof HTMLElement) {
    chestEls.set(id, el)
  } else {
    chestEls.delete(id)
  }
}

/** 掉落起点：树上宝箱的位置与大小，固定定位元素从这里飞到屏幕中央 */
const flyStyle = computed(() => {
  const start = flyStart.value
  if (!start) return {}
  const viewportWidth = window.innerWidth
  const viewportHeight = window.innerHeight
  return {
    left: `${start.x}px`,
    top: `${start.y}px`,
    // 宝箱精灵是 1em × 1em，font-size 直接等于树上量到的边长
    fontSize: `${Math.min(start.size, 96)}px`,
    '--fly-x': `${viewportWidth / 2 - start.x}px`,
    '--fly-y': `${Math.round(viewportHeight * 0.4) - start.y}px`,
  }
})

function startOpen(chest: CheckinChestView) {
  if (phase.value !== 'idle' || chest.state !== 'CLAIMABLE') return
  const host = chestEls.get(chest.id)
  if (!host) return
  // 量宝箱本体而不是外层定位块：外层还包着下方的门槛标签，宽度会偏大
  const box = host.querySelector('.chest') ?? host
  const rect = box.getBoundingClientRect()
  activeChest.value = chest
  flyStart.value = {
    x: rect.left + rect.width / 2,
    y: rect.top + rect.height / 2,
    size: rect.width,
  }
  phase.value = 'shaking'
  shakeId.value = chest.id
  later(() => {
    shakeId.value = null
    phase.value = 'falling'
    // 等掉落中的宝箱挂载完成后加 drop 类，CSS 过渡才会从树上位置开始
    requestAnimationFrame(() => {
      requestAnimationFrame(() => { dropping.value = true })
    })
    later(() => { phase.value = 'landed' }, 720)
  }, 560)
}

async function hitChest() {
  if (phase.value !== 'landed' || !activeChest.value) return
  phase.value = 'opening'
  const chest = activeChest.value
  try {
    overview.value = await openCheckinChest(chest.id)
    later(() => { phase.value = 'reward' }, 900)
  } catch {
    // 接口错误提示已经由 http 层统一弹出；刷新总览，避免宝箱状态和真实情况不一致
    closeStage()
    void load()
  }
}

function onMaskClick() {
  if (phase.value === 'landed' || phase.value === 'reward') {
    closeStage()
  }
}

function closeStage() {
  clearTimers()
  phase.value = 'idle'
  activeChest.value = null
  flyStart.value = null
  dropping.value = false
  shakeId.value = null
}

function rewardIcon(type: string) {
  return type === 'COUPON' ? Ticket : Trophy
}

function rewardText(type: string, amount: number): string {
  return type === 'COUPON' ? `${amount} 张优惠券` : `${amount} 次抽奖机会`
}

function goUse(type: string) {
  closeStage()
  router.push(type === 'COUPON' ? '/user/coupons' : '/activities')
}

onMounted(async () => {
  if (!userStore.isLoggedIn) {
    router.replace({ path: '/login', query: { redirect: '/checkin' } })
    return
  }
  await load()
})

onBeforeUnmount(clearTimers)
</script>

<template>
  <div v-loading="loading" class="checkin-page">
    <!-- ── 顶部：标题 + 能量 + 签到按钮 ── -->
    <section class="hero">
      <div class="hero-copy">
        <p class="eyebrow">DAILY CHECK-IN</p>
        <h1 class="hero-title">签到有礼 · 招财树</h1>
        <p class="hero-sub">
          工作日签到 +10 能量，周末 +20 能量；能量越高，能摇下来的宝箱越多
        </p>
        <div class="energy-line">
          <div class="energy-bar">
            <i :style="{ width: `${monthProgress}%` }"></i>
          </div>
          <span class="energy-hint">
            <template v-if="nextChest">
              距离「{{ nextChest.energyThreshold }} 能量宝箱」还差
              <b>{{ energyToNext }}</b> 能量
            </template>
            <template v-else>本月宝箱已全部解锁</template>
          </span>
        </div>
      </div>

      <div class="energy-board">
        <p class="energy-caption">本月能量</p>
        <p class="energy-value">
          <span class="energy-num">{{ overview?.energy ?? 0 }}</span>
          <span class="energy-unit">点</span>
        </p>
        <p class="energy-days">已签到 {{ overview?.signedDays.length ?? 0 }} 天</p>
        <button
          type="button"
          class="sign-btn"
          :class="{ done: overview?.signedToday }"
          :disabled="!overview || overview.signedToday || signing"
          @click="sign"
        >
          <template v-if="overview?.signedToday">今日已签到 +{{ overview.todayEnergy }}</template>
          <template v-else>签到领 {{ overview?.todayEnergy ?? energyFor(new Date()) }} 能量</template>
        </button>
        <span v-if="floatEnergy !== null" class="energy-float">+{{ floatEnergy }}</span>
      </div>
    </section>

    <!-- ── 招财树 ── -->
    <section class="tree-card">
      <div class="tree-scene">
        <div class="tree-sprite" aria-hidden="true"></div>
        <span
          v-for="(coin, index) in COINS"
          :key="index"
          class="coin"
          aria-hidden="true"
          :style="{ ...coin, animationDelay: `${index * 0.7}s` }"
        ></span>

        <div
          v-for="item in treeChests"
          :key="item.chest.id"
          :ref="(el) => setChestRef(item.chest.id, el)"
          class="chest-spot"
          :class="{
            shaking: shakeId === item.chest.id,
            claimable: item.chest.state === 'CLAIMABLE',
            falling: shakeId === item.chest.id && phase === 'shaking',
          }"
          :style="{ ...item.style, '--delay': item.delay }"
          @click="startOpen(item.chest)"
        >
          <span class="rope"></span>
          <span class="chest-bob">
            <Chest
              :state="item.chest.state === 'CLAIMABLE' ? 'claimable'
                : item.chest.state === 'CLAIMED' ? 'claimed' : 'locked'"
            />
          </span>
          <span class="chest-tip">
            {{ item.chest.energyThreshold }} 能量 · {{ item.chest.stateLabel }}
          </span>
        </div>
      </div>

      <p class="tree-hint" :class="{ active: hasClaimable }">
        <template v-if="hasClaimable">能量够了！点一下发光的宝箱，把它摇下来</template>
        <template v-else-if="overview?.chests.length">继续签到攒能量，解锁更多宝箱</template>
      </p>
    </section>

    <!-- ── 本月签到日历 ── -->
    <section class="month-card">
      <header class="month-head">
        <h2 class="month-title">本月签到</h2>
        <span class="month-sub">{{ monthLabel }}</span>
      </header>
      <div class="weekday-row">
        <span v-for="label in ['一', '二', '三', '四', '五', '六', '日']" :key="label">{{ label }}</span>
      </div>
      <div class="calendar-grid">
        <span
          v-for="(cell, index) in calendarCells"
          :key="index"
          class="day"
          :class="{
            blank: cell === null,
            signed: cell !== null && signedSet.has(cell),
            today: cell === todayDay,
            weekend: index % 7 >= 5,
          }"
        >
          <template v-if="cell !== null">
            <span class="day-num">{{ cell }}</span>
            <span v-if="signedSet.has(cell)" class="day-check">
              <el-icon><Present /></el-icon>
            </span>
          </template>
        </span>
      </div>
      <p class="month-legend">每月 1 号能量清零重新累计 · 宝箱每月可各领一次</p>
    </section>

    <!-- ── 宝箱开启舞台 ── -->
    <Teleport to="body">
      <div v-if="phase !== 'idle' && phase !== 'shaking'" class="chest-stage">
        <div class="stage-mask" @click="onMaskClick"></div>

        <div
          class="fly-chest"
          :class="{ drop: dropping, landed: phase === 'landed' }"
          :style="flyStyle"
          @click.stop="hitChest"
        >
          <Chest
            state="claimable"
            :opening="phase === 'opening' || phase === 'reward'"
          />
          <span v-if="phase === 'landed'" class="tap-hint">点我开箱</span>
        </div>

        <div v-if="phase === 'reward' && activeChest" class="reward-panel">
          <p class="reward-eyebrow">CHEST OPENED</p>
          <h3 class="reward-title">宝箱开启！</h3>
          <ul class="reward-list">
            <li v-for="(reward, index) in activeChest.rewards" :key="index" class="reward-item">
              <el-icon class="reward-icon"><component :is="rewardIcon(reward.rewardType)" /></el-icon>
              <span class="reward-name">{{ reward.label }}</span>
              <span class="reward-amount">{{ rewardText(reward.rewardType, reward.amount) }}</span>
            </li>
          </ul>
          <p class="reward-note">
            {{ activeChest.rewards.some((r) => r.rewardType === 'LOTTERY_CHANCE')
              ? '抽奖机会已到账，去幸运转盘试试手气'
              : '优惠券已放入「我的优惠券」' }}
          </p>
          <button type="button" class="reward-btn" @click="closeStage">收下奖励</button>
          <button
            type="button"
            class="reward-btn ghost"
            @click="goUse(activeChest.rewards[0]?.rewardType ?? 'COUPON')"
          >
            去看看
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.checkin-page {
  max-width: 1040px;
  margin: 0 auto;
  padding-bottom: 20px;
  min-height: 320px;
}

/* ── 顶部 ── */
.hero {
  display: flex;
  align-items: stretch;
  justify-content: space-between;
  gap: 24px;
  padding: 26px 30px;
  background:
    radial-gradient(circle at 12% 20%, rgba(255, 226, 150, 0.55), transparent 45%),
    linear-gradient(135deg, #fdf6e3, #fff);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
}

.eyebrow {
  margin: 0;
  font-size: 11px;
  font-weight: 700;
  letter-spacing: 0.18em;
  color: #cf8d33;
}

.hero-title {
  margin: 8px 0 10px;
  font-size: 26px;
  font-weight: 700;
  color: var(--c-text);
}

.hero-sub {
  margin: 0;
  font-size: 13px;
  color: var(--c-text-2);
}

.energy-line {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-top: 18px;
}

.energy-bar {
  flex: 1;
  max-width: 320px;
  height: 10px;
  overflow: hidden;
  background: #f0e2c4;
  border-radius: 999px;
}

.energy-bar i {
  display: block;
  height: 100%;
  background: linear-gradient(90deg, #ffd75e, #f5a623);
  border-radius: inherit;
  transition: width 0.6s ease;
}

.energy-hint {
  font-size: 12px;
  color: var(--c-text-2);
  white-space: nowrap;
}

.energy-hint b {
  color: #e08a1e;
}

.energy-board {
  position: relative;
  flex: none;
  width: 210px;
  padding: 16px 18px;
  text-align: center;
  background: #fff;
  border: 1px solid #f3e2bb;
  border-radius: 16px;
  box-shadow: 0 10px 24px rgba(224, 168, 60, 0.16);
}

.energy-caption {
  margin: 0;
  font-size: 12px;
  color: var(--c-text-3);
}

.energy-value {
  margin: 4px 0 0;
  color: #e08a1e;
}

.energy-num {
  font-size: 40px;
  font-weight: 700;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.energy-unit {
  margin-left: 2px;
  font-size: 13px;
}

.energy-days {
  margin: 6px 0 12px;
  font-size: 12px;
  color: var(--c-text-2);
}

.sign-btn {
  width: 100%;
  padding: 11px 0;
  font-family: inherit;
  font-size: 14px;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(135deg, #ffb347, #ef8a2b);
  border: none;
  border-radius: 999px;
  cursor: pointer;
  box-shadow: 0 6px 14px rgba(239, 138, 43, 0.32);
  transition: transform 0.15s, box-shadow 0.15s, opacity 0.15s;
}

.sign-btn:hover:not(:disabled) {
  transform: translateY(-1px);
  box-shadow: 0 8px 18px rgba(239, 138, 43, 0.4);
}

.sign-btn.done,
.sign-btn:disabled {
  color: #a9741f;
  background: #f6e8c8;
  box-shadow: none;
  cursor: default;
}

.energy-float {
  position: absolute;
  right: 26px;
  top: 40px;
  font-size: 18px;
  font-weight: 700;
  color: #f0952c;
  pointer-events: none;
  animation: float-up 1.2s ease-out forwards;
}

/* ── 招财树 ── */
.tree-card {
  margin-top: 20px;
  padding: 18px 20px 8px;
  background:
    radial-gradient(circle at 50% 0%, rgba(168, 224, 129, 0.35), transparent 58%),
    linear-gradient(180deg, #f2fbec, #fff);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
}

.tree-scene {
  position: relative;
  max-width: 660px;
  margin: 0 auto;
  aspect-ratio: 1 / 1;
  overflow: hidden;
  border-radius: 24px;
}

/* 插画版招财树（用户提供）；整棵树轻微摆动，像被风吹着 */
.tree-sprite {
  position: absolute;
  inset: 0;
  background-image: url('/checkin/tree.webp');
  background-repeat: no-repeat;
  background-size: cover;
  background-position: center;
  transform-origin: 50% 88%;
  animation: tree-sway 6s ease-in-out infinite;
}

.coin {
  position: absolute;
  width: 12px;
  height: 12px;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #fff2ae, #ffd24d 55%, #d99a1e);
  box-shadow: 0 0 8px rgba(255, 205, 70, 0.85);
  pointer-events: none;
  animation: coin-twinkle 2.4s ease-in-out infinite;
}

.chest-spot {
  position: absolute;
  display: flex;
  flex-direction: column;
  align-items: center;
  transform: translate(-50%, -50%);
  user-select: none;
}

.chest-spot .rope {
  width: 2px;
  height: 24px;
  background: linear-gradient(180deg, rgba(138, 90, 43, 0.15), #b07a3c);
  transform: translateY(4px);
}

/* 树上的宝箱比组件默认 56px 略大，方便点中 */
.chest-spot .chest {
  font-size: 72px;
}

.chest-bob {
  display: block;
  animation: bob 2.8s ease-in-out infinite;
  animation-delay: var(--delay);
}

.chest-spot.claimable {
  cursor: pointer;
}

.chest-spot.claimable .chest-bob {
  animation: bob 1.8s ease-in-out infinite;
}

.chest-spot.claimable:hover .chest-bob {
  animation: none;
  transform: scale(1.08);
  transition: transform 0.2s ease;
}

.chest-tip {
  margin-top: 4px;
  padding: 2px 8px;
  font-size: 10px;
  color: #6f5a33;
  background: rgba(255, 255, 255, 0.82);
  border-radius: 999px;
  white-space: nowrap;
}

.chest-spot.claimable .chest-tip {
  color: #a4620f;
  background: #fff2cf;
}

.chest-spot.shaking .chest-bob {
  animation: shake 0.56s ease-in-out;
}

.tree-hint {
  margin: 6px 0 12px;
  text-align: center;
  font-size: 12px;
  color: var(--c-text-3);
}

.tree-hint.active {
  color: #d37a12;
  font-weight: 600;
}

/* ── 日历 ── */
.month-card {
  margin-top: 20px;
  padding: 20px 22px;
  background: var(--c-card);
  border-radius: var(--radius-card);
  box-shadow: var(--shadow-card);
}

.month-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.month-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: var(--c-text);
}

.month-sub {
  font-size: 12px;
  color: var(--c-text-3);
}

.weekday-row,
.calendar-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 6px;
}

.weekday-row {
  margin-top: 14px;
  font-size: 11px;
  color: var(--c-text-3);
  text-align: center;
}

.calendar-grid {
  margin-top: 6px;
}

.day {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 52px;
  font-size: 13px;
  color: var(--c-text-2);
  background: #faf9f7;
  border: 1px solid transparent;
  border-radius: 10px;
}

.day.blank {
  background: transparent;
}

.day.weekend {
  color: #d08a2e;
}

.day.signed {
  color: #2f7b3c;
  background: #ecf8e6;
  border-color: #cbe8bb;
}

.day.today {
  border-color: #f0b04a;
  box-shadow: 0 0 0 2px rgba(240, 176, 74, 0.22);
}

.day-check {
  margin-top: 2px;
  font-size: 11px;
  color: #4c9b48;
}

.month-legend {
  margin: 12px 0 0;
  font-size: 11px;
  color: var(--c-text-3);
}

/* ── 宝箱舞台 ── */
.chest-stage {
  position: fixed;
  inset: 0;
  z-index: 2000;
}

.stage-mask {
  position: absolute;
  inset: 0;
  background: rgba(28, 20, 8, 0.46);
  backdrop-filter: blur(2px);
  animation: mask-in 0.25s ease-out;
}

.fly-chest {
  position: fixed;
  transform: translate(-50%, -50%) scale(1);
  transform-origin: center;
  transition: transform 0.72s cubic-bezier(0.33, 1.28, 0.55, 1);
  will-change: transform;
}

.fly-chest.drop {
  transform:
    translate(calc(-50% + var(--fly-x)), calc(-50% + var(--fly-y)))
    scale(2.4);
}

.fly-chest.landed {
  cursor: pointer;
}

.fly-chest.landed :deep(.chest) {
  animation: land-bounce 0.45s ease-out;
}

.tap-hint {
  position: absolute;
  left: 50%;
  top: 108%;
  transform: translateX(-50%);
  padding: 4px 12px;
  font-size: 12px;
  white-space: nowrap;
  color: #fff;
  background: rgba(0, 0, 0, 0.55);
  border-radius: 999px;
  animation: hint-pulse 1.2s ease-in-out infinite;
}

.reward-panel {
  position: absolute;
  left: 50%;
  top: 50%;
  width: min(360px, calc(100vw - 48px));
  padding: 24px 24px 20px;
  text-align: center;
  background: linear-gradient(180deg, #fffdf5, #fff);
  border-radius: 20px;
  box-shadow: 0 24px 60px rgba(60, 36, 4, 0.32);
  transform: translate(-50%, -50%);
  animation: panel-in 0.35s cubic-bezier(0.34, 1.4, 0.64, 1);
}

.reward-eyebrow {
  margin: 0;
  font-size: 10px;
  font-weight: 700;
  letter-spacing: 0.2em;
  color: #cf8d33;
}

.reward-title {
  margin: 8px 0 16px;
  font-size: 20px;
  color: var(--c-text);
}

.reward-list {
  margin: 0;
  padding: 0;
  list-style: none;
  text-align: left;
}

.reward-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 14px;
  background: #fff7e2;
  border: 1px solid #f4e3ba;
  border-radius: 12px;
}

.reward-item + .reward-item {
  margin-top: 8px;
}

.reward-icon {
  flex: none;
  font-size: 18px;
  color: #e08a1e;
}

.reward-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  font-size: 13px;
  color: var(--c-text);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.reward-amount {
  flex: none;
  font-size: 12px;
  color: #a4620f;
}

.reward-note {
  margin: 14px 0 16px;
  font-size: 12px;
  color: var(--c-text-3);
}

.reward-btn {
  width: 100%;
  padding: 11px 0;
  font-family: inherit;
  font-size: 14px;
  font-weight: 600;
  color: #fff;
  background: linear-gradient(135deg, #ffb347, #ef8a2b);
  border: none;
  border-radius: 999px;
  cursor: pointer;
}

.reward-btn + .reward-btn {
  margin-top: 8px;
}

.reward-btn.ghost {
  color: var(--c-text-2);
  background: #fff;
  border: 1px solid var(--el-border-color);
}

/* ── 动画 ── */
@keyframes bob {
  0%,
  100% {
    transform: translateY(0);
  }
  50% {
    transform: translateY(-5px);
  }
}

@keyframes tree-sway {
  0%,
  100% {
    transform: rotate(-0.6deg);
  }
  50% {
    transform: rotate(0.6deg);
  }
}

@keyframes coin-twinkle {
  0%,
  100% {
    opacity: 0.35;
    transform: translate(-50%, -50%) scale(0.85);
  }
  50% {
    opacity: 1;
    transform: translate(-50%, -50%) scale(1.1);
  }
}

@keyframes shake {
  0%,
  100% {
    transform: rotate(0);
  }
  20% {
    transform: rotate(-7deg);
  }
  40% {
    transform: rotate(6deg);
  }
  60% {
    transform: rotate(-5deg);
  }
  80% {
    transform: rotate(4deg);
  }
}

@keyframes land-bounce {
  0% {
    transform: translateY(0) scale(1);
  }
  45% {
    transform: translateY(-8px) scale(1.03);
  }
  100% {
    transform: translateY(0) scale(1);
  }
}

@keyframes float-up {
  0% {
    opacity: 0;
    transform: translateY(8px) scale(0.8);
  }
  30% {
    opacity: 1;
    transform: translateY(0) scale(1.05);
  }
  100% {
    opacity: 0;
    transform: translateY(-26px) scale(1);
  }
}

@keyframes mask-in {
  from {
    opacity: 0;
  }
  to {
    opacity: 1;
  }
}

@keyframes hint-pulse {
  0%,
  100% {
    opacity: 0.72;
  }
  50% {
    opacity: 1;
  }
}

@keyframes panel-in {
  0% {
    opacity: 0;
    transform: translate(-50%, -46%) scale(0.9);
  }
  100% {
    opacity: 1;
    transform: translate(-50%, -50%) scale(1);
  }
}

@media (max-width: 760px) {
  .hero {
    flex-direction: column;
    padding: 22px 20px;
  }

  .hero-title {
    font-size: 22px;
  }

  .energy-board {
    width: 100%;
  }

  .energy-line {
    flex-direction: column;
    align-items: flex-start;
    gap: 8px;
  }

  .energy-bar {
    width: 100%;
    max-width: none;
  }

  .chest-tip {
    font-size: 9px;
    padding: 1px 6px;
  }

  .day {
    height: 44px;
    font-size: 12px;
  }
}
</style>
