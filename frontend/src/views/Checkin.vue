<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Coin, Ticket, Trophy } from '@element-plus/icons-vue'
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
const signBurst = ref(false)
let burstTimer: number | null = null

/** 宝箱在树上的五个悬挂点（按能量从低到高，从左到右） */
const SPOTS = [
  { left: '20%', top: '52%' },
  { left: '34%', top: '40%' },
  { left: '50%', top: '55%' },
  { left: '66%', top: '40%' },
  { left: '80%', top: '52%' },
]

/** 树冠上的金币点缀（百分比相对整棵树） */
const COINS = [
  { left: '22%', top: '24%' },
  { left: '38%', top: '13%' },
  { left: '56%', top: '20%' },
  { left: '72%', top: '12%' },
  { left: '79%', top: '32%' },
  { left: '47%', top: '37%' },
]

/** 场景里慢慢飘动的云朵 */
const CLOUDS = [
  {
    style: {
      top: '10%', left: '4%', width: '150px', height: '38px', opacity: 0.9,
      animationDuration: '46s', animationDelay: '0s',
    },
  },
  {
    style: {
      top: '24%', right: '6%', width: '120px', height: '30px', opacity: 0.7,
      animationDuration: '54s', animationDelay: '-12s',
    },
  },
  {
    style: {
      top: '46%', left: '2%', width: '100px', height: '26px', opacity: 0.5,
      animationDuration: '60s', animationDelay: '-24s',
    },
  },
]

/** 签到成功时按钮迸出的金币粒子方向 */
const BURST_DIRS = Array.from({ length: 10 }, (_, i) => {
  const angle = (Math.PI * 2 * i) / 10
  return {
    x: `${Math.round(Math.cos(angle) * 56)}px`,
    y: `${Math.round(Math.sin(angle) * 56)}px`,
  }
})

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
    signBurst.value = true
    window.setTimeout(() => { floatEnergy.value = null }, 1200)
    if (burstTimer !== null) window.clearTimeout(burstTimer)
    burstTimer = window.setTimeout(() => { signBurst.value = false }, 950)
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
    // 宝箱容器是 1em × 1em，font-size 直接等于树上量到的边长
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
    later(() => { phase.value = 'reward' }, 1100)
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

onBeforeUnmount(() => {
  clearTimers()
  if (burstTimer !== null) window.clearTimeout(burstTimer)
})
</script>

<template>
  <div v-loading="loading" class="checkin-page">
    <!-- ── 天空草原场景：标题 + 能量卡 + 招财树 ── -->
    <section class="sky-stage">
      <div class="sun-glow" aria-hidden="true"></div>
      <span
        v-for="(cloud, index) in CLOUDS"
        :key="`cloud-${index}`"
        class="cloud"
        aria-hidden="true"
        :style="cloud.style"
      ></span>

      <header class="stage-head">
        <h1 class="hero-title">签到有礼 · 招财树</h1>
        <p class="hero-sub">工作日签到 +10 能量，周末 +20 能量，攒够能量把宝箱摇下来</p>
      </header>

      <aside class="energy-board">
        <p class="energy-caption">本月能量</p>
        <p class="energy-value">
          <span class="energy-num">{{ overview?.energy ?? 0 }}</span>
          <span class="energy-unit">点</span>
        </p>
        <p class="energy-days">已签到 {{ overview?.signedDays.length ?? 0 }} 天</p>
        <div class="energy-bar">
          <i :style="{ width: `${monthProgress}%` }"></i>
        </div>
        <span class="energy-hint">
          <template v-if="nextChest">
            距「{{ nextChest.energyThreshold }} 能量宝箱」还差
            <b>{{ energyToNext }}</b> 能量
          </template>
          <template v-else>本月宝箱已全部解锁</template>
        </span>
        <button
          type="button"
          class="sign-btn"
          :class="{ done: overview?.signedToday }"
          :disabled="!overview || overview.signedToday || signing"
          @click="sign"
        >
          <span v-if="signBurst" class="sign-burst" aria-hidden="true">
            <i
              v-for="(dir, index) in BURST_DIRS"
              :key="index"
              :style="{ '--dx': dir.x, '--dy': dir.y, animationDelay: `${index * 18}ms` }"
            ></i>
          </span>
          <template v-if="overview?.signedToday">今日已签到 +{{ overview.todayEnergy }}</template>
          <template v-else>签到领 {{ overview?.todayEnergy ?? energyFor(new Date()) }} 能量</template>
        </button>
        <span v-if="floatEnergy !== null" class="energy-float">+{{ floatEnergy }}</span>
      </aside>

      <div class="tree-scene">
        <div class="tree-glow" aria-hidden="true"></div>
        <div class="tree-sprite" aria-hidden="true"></div>
        <div class="meadow" aria-hidden="true"></div>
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
          :role="item.chest.state === 'CLAIMABLE' ? 'button' : undefined"
          :tabindex="item.chest.state === 'CLAIMABLE' ? 0 : undefined"
          :aria-label="`${item.chest.energyThreshold} 能量宝箱，${item.chest.stateLabel}`"
          @click="startOpen(item.chest)"
          @keydown.enter.prevent="startOpen(item.chest)"
          @keydown.space.prevent="startOpen(item.chest)"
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
        <span class="month-legend-inline">每月 1 号能量清零 · 宝箱每月各领一次</span>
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
              <el-icon><Coin /></el-icon>
            </span>
          </template>
        </span>
      </div>
      <p class="month-legend">每个自然月能量清零重新累计，宝箱每月可各领一次</p>
    </section>

    <!-- ── 宝箱开启舞台 ── -->
    <Teleport to="body">
      <div v-if="phase !== 'idle' && phase !== 'shaking'" class="chest-stage">
        <div class="stage-mask" @click="onMaskClick"></div>

        <div
          class="fly-chest"
          :class="{ drop: dropping, landed: phase === 'landed' }"
          :style="flyStyle"
          role="button"
          tabindex="0"
          aria-label="打开宝箱"
          @click.stop="hitChest"
          @keydown.enter.prevent="hitChest"
          @keydown.space.prevent="hitChest"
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
  padding-bottom: 24px;
  min-height: 320px;
}

/* ── 天空草原场景 ── */
.sky-stage {
  position: relative;
  overflow: hidden;
  padding: 34px 26px 14px;
  border-radius: 28px;
  background:
    radial-gradient(circle at 18% 4%, rgba(255, 244, 200, 0.55), transparent 34%),
    linear-gradient(180deg, #63b6ec 0%, #8ccaf0 26%, #bfe6f7 58%, #e6f6ea 80%, #d9efc0 100%);
  box-shadow: 0 24px 48px rgba(52, 110, 150, 0.18);
}

.sun-glow {
  position: absolute;
  top: -130px;
  left: 8%;
  width: 380px;
  height: 380px;
  border-radius: 50%;
  background: radial-gradient(circle, rgba(255, 246, 205, 0.85), rgba(255, 246, 205, 0) 70%);
  pointer-events: none;
}

.cloud {
  position: absolute;
  border-radius: var(--radius-pill);
  background: rgba(255, 255, 255, 0.8);
  filter: blur(10px);
  pointer-events: none;
}

.stage-head {
  position: relative;
  z-index: 2;
  text-align: center;
}

.hero-title {
  margin: 0 0 8px;
  font-size: 34px;
  font-weight: 800;
  letter-spacing: 0.04em;
  color: #17553a;
  text-shadow: 0 1px 0 rgba(255, 255, 255, 0.45), 0 6px 22px rgba(255, 255, 255, 0.55);
}

.hero-sub {
  margin: 0;
  font-size: 13px;
  color: #2a5e41;
}

/* 右上角能量卡 */
.energy-board {
  position: absolute;
  z-index: 5;
  top: 26px;
  right: 26px;
  width: 216px;
  padding: 16px 18px 18px;
  text-align: center;
  background: rgba(255, 255, 255, 0.92);
  border: 1px solid rgba(255, 255, 255, 0.85);
  border-radius: 20px;
  box-shadow: 0 16px 36px rgba(31, 89, 126, 0.16);
}

.energy-caption {
  margin: 0;
  font-size: 12px;
  color: #5f6d58;
}

.energy-value {
  margin: 2px 0 0;
  color: #a4620f;
}

.energy-num {
  font-size: 42px;
  font-weight: 800;
  line-height: 1.05;
  font-variant-numeric: tabular-nums;
  text-shadow: 0 2px 0 rgba(255, 255, 255, 0.6);
}

.energy-unit {
  margin-left: 2px;
  font-size: 13px;
}

.energy-days {
  margin: 4px 0 10px;
  font-size: 12px;
  color: #5f6d58;
}

.energy-bar {
  height: 9px;
  overflow: hidden;
  background: #f1e3c2;
  border-radius: var(--radius-pill);
}

.energy-bar i {
  display: block;
  height: 100%;
  background: linear-gradient(90deg, #ffd75e, #f5a623);
  border-radius: inherit;
  transition: width 0.6s ease;
}

.energy-hint {
  display: block;
  min-height: 16px;
  margin-top: 8px;
  font-size: 11px;
  color: #5f6d58;
}

.energy-hint b {
  color: #a4620f;
}

.sign-btn {
  position: relative;
  width: 100%;
  margin-top: 12px;
  padding: 12px 0;
  font-family: inherit;
  font-size: 14px;
  font-weight: 800;
  letter-spacing: 0.02em;
  color: #4a2c06;
  background: linear-gradient(135deg, #ffd257, #f39a1f);
  border: none;
  border-radius: var(--radius-pill);
  cursor: pointer;
  box-shadow: 0 10px 22px rgba(233, 150, 31, 0.42), inset 0 1px 0 rgba(255, 255, 255, 0.55);
  transition: transform 0.15s, box-shadow 0.15s;
}

.sign-btn:hover:not(:disabled) {
  transform: translateY(-1px) scale(1.01);
  box-shadow: 0 14px 26px rgba(233, 150, 31, 0.5), inset 0 1px 0 rgba(255, 255, 255, 0.55);
}

.sign-btn:focus-visible {
  outline: 3px solid #17553a;
  outline-offset: 3px;
}

.sign-btn.done,
.sign-btn:disabled {
  color: #8a5a12;
  background: #f6e8c8;
  box-shadow: none;
  cursor: default;
}

.energy-float {
  position: absolute;
  right: 24px;
  top: 42px;
  font-size: 18px;
  font-weight: 800;
  color: #8a4f0a;
  pointer-events: none;
  animation: float-up 1.2s ease-out forwards;
}

/* 签到成功迸出的金币粒子 */
.sign-burst {
  position: absolute;
  inset: 0;
  pointer-events: none;
}

.sign-burst i {
  position: absolute;
  left: 50%;
  top: 50%;
  width: 7px;
  height: 7px;
  margin: -3.5px 0 0 -3.5px;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #fff3b0, #ffcf4d 60%, #e09a1c);
  opacity: 0;
  animation: coin-burst 0.9s ease-out forwards;
}

/* ── 招财树 ── */
.tree-scene {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 620px;
  margin: 6px auto 0;
  aspect-ratio: 1 / 1;
}

.tree-glow {
  position: absolute;
  left: 50%;
  top: 52%;
  width: 78%;
  height: 66%;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: radial-gradient(ellipse, rgba(255, 248, 214, 0.5), transparent 66%);
  pointer-events: none;
}

/* 招财树插画（已从原图抠出透明底），整棵树轻微摇摆 */
.tree-sprite {
  position: absolute;
  inset: 0;
  z-index: 0;
  background-image: url('/checkin/tree.webp');
  background-repeat: no-repeat;
  background-size: contain;
  background-position: center bottom;
  transform-origin: 50% 88%;
  animation: tree-sway 6s ease-in-out infinite;
}

/* 树下的草坡，把树的底边与场景接起来 */
.meadow {
  position: absolute;
  left: 50%;
  bottom: 5%;
  z-index: 1;
  width: 92%;
  height: 15%;
  transform: translateX(-50%);
  background: radial-gradient(
    ellipse at 50% 100%,
    rgba(140, 200, 92, 0.62) 0%,
    rgba(164, 214, 116, 0.42) 42%,
    rgba(198, 230, 164, 0.18) 60%,
    transparent 74%
  );
  filter: blur(1px);
  pointer-events: none;
}

.coin {
  position: absolute;
  z-index: 2;
  width: 11px;
  height: 11px;
  transform: translate(-50%, -50%);
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #fff2ae, #ffd24d 55%, #d99a1e);
  box-shadow: 0 0 10px rgba(255, 205, 70, 0.9);
  pointer-events: none;
  animation: coin-twinkle 2.4s ease-in-out infinite;
}

.chest-spot {
  position: absolute;
  z-index: 3;
  display: flex;
  flex-direction: column;
  align-items: center;
  transform: translate(-50%, -50%);
  user-select: none;
}

.chest-spot .rope {
  display: block;
  width: 2px;
  height: 22px;
  background: linear-gradient(180deg, rgba(214, 164, 90, 0), #d8a24a 55%, #b9792b);
  transform: translateY(4px);
}

/* 绳底的小金珠 */
.chest-spot .rope::after {
  content: '';
  display: block;
  width: 5px;
  height: 5px;
  margin: 21px auto 0;
  border-radius: 50%;
  background: radial-gradient(circle at 35% 30%, #fff2ae, #e6b040 70%);
  box-shadow: 0 0 6px rgba(255, 200, 80, 0.8);
}

.chest-spot .chest {
  font-size: 84px;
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

.chest-spot.claimable:focus-visible {
  outline: 3px solid #ffd75e;
  outline-offset: 6px;
  border-radius: var(--radius-lg);
}

.chest-tip {
  margin-top: 5px;
  padding: 3px 9px;
  font-size: 10px;
  font-weight: 600;
  color: #5c4416;
  background: rgba(255, 252, 240, 0.92);
  border: 1px solid rgba(255, 226, 150, 0.9);
  border-radius: var(--radius-pill);
  white-space: nowrap;
  box-shadow: 0 2px 6px rgba(60, 42, 10, 0.12);
}

.chest-spot.claimable .chest-tip {
  color: #8a5a12;
  background: #fff3cf;
  border-color: #f5c96a;
}

.chest-spot.shaking .chest-bob {
  animation: shake 0.56s ease-in-out;
}

.tree-hint {
  position: relative;
  z-index: 2;
  margin: 0 0 8px;
  text-align: center;
  font-size: 13px;
  color: #4f7130;
}

.tree-hint.active {
  color: #8a5a12;
  font-weight: 700;
}

/* ── 签到日历 ── */
.month-card {
  margin-top: 22px;
  padding: 22px 24px 20px;
  background: #fff;
  border: 1px solid #f4ecda;
  border-radius: 22px;
  box-shadow: 0 14px 34px rgba(120, 110, 80, 0.1);
}

.month-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
}

.month-title {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: #3f4a36;
}

.month-sub {
  font-size: 12px;
  color: #6f7a63;
}

.month-legend-inline {
  margin-left: auto;
  font-size: 11px;
  color: #6f7a63;
}

.weekday-row,
.calendar-grid {
  display: grid;
  grid-template-columns: repeat(7, minmax(0, 1fr));
  gap: 8px;
}

.weekday-row {
  margin-top: 16px;
  font-size: 11px;
  letter-spacing: 0.06em;
  color: #6f7a63;
  text-align: center;
}

.calendar-grid {
  margin-top: 8px;
}

.day {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 50px;
  font-size: 13px;
  color: #6b7463;
  background: #faf9f5;
  border: 1.5px solid transparent;
  border-radius: var(--radius-lg);
  transition: background 0.2s, border-color 0.2s;
}

.day.blank {
  background: transparent;
}

.day.weekend {
  color: #c98a2e;
}

.day.signed {
  color: #8a5a12;
  background: linear-gradient(180deg, #fff3cf, #ffe6a1);
  border-color: #f2ce74;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.8);
}

.day.signed .day-check {
  color: #d28f24;
}

.day.today {
  border-color: #f0b04a;
  box-shadow: 0 0 0 3px rgba(240, 176, 74, 0.18);
}

.day-num {
  font-weight: 600;
}

.day-check {
  margin-top: 1px;
  font-size: 11px;
  line-height: 1;
}

.month-legend {
  margin: 14px 0 0;
  font-size: 11px;
  color: #6f7a63;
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
  transition: transform 0.68s cubic-bezier(0.16, 1, 0.3, 1);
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

.fly-chest:focus-visible {
  outline: 3px solid #ffd75e;
  outline-offset: 10px;
  border-radius: var(--radius-card);
}

.fly-chest.landed :deep(.chest) {
  animation: land-settle 0.4s ease-out;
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
  border-radius: var(--radius-pill);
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
  animation: panel-in 0.35s cubic-bezier(0.22, 1, 0.36, 1);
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
  border-radius: var(--radius-lg);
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
  font-weight: 800;
  color: #4a2c06;
  background: linear-gradient(135deg, #ffd257, #f39a1f);
  border: none;
  border-radius: var(--radius-pill);
  cursor: pointer;
}

.reward-btn + .reward-btn {
  margin-top: 8px;
}

.reward-btn:focus-visible {
  outline: 3px solid #17553a;
  outline-offset: 3px;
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

@keyframes land-settle {
  0% {
    transform: translateY(0) scale(1.08, 0.92);
  }
  60% {
    transform: translateY(0) scale(0.98, 1.02);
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

@keyframes coin-burst {
  0% {
    opacity: 1;
    transform: translate(0, 0) scale(0.6);
  }
  100% {
    opacity: 0;
    transform: translate(var(--dx), var(--dy)) scale(0.2);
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

@media (max-width: 860px) {
  .sky-stage {
    padding: 26px 16px 12px;
  }

  .hero-title {
    font-size: 26px;
  }

  .energy-board {
    position: static;
    width: auto;
    max-width: 380px;
    margin: 16px auto 0;
  }

  .tree-scene {
    margin-top: 10px;
  }

  .chest-spot .chest {
    font-size: 64px;
  }

  .chest-tip {
    font-size: 9px;
    padding: 2px 7px;
  }

  .month-legend-inline {
    display: none;
  }

  .day {
    height: 44px;
    font-size: 12px;
  }
}
</style>
