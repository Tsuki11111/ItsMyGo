<script setup lang="ts">
/**
 * 宝箱：使用 CC0 像素风精灵图（4×4，共 16 帧闭合 → 打开 → 合上）。
 *
 * - 树上静止时显示第 0 帧（闭合）；locked 灰暗、claimable 金色发光、claimed 褪色
 * - opening 时用 CSS 关键帧逐帧播放 0→10 帧（打开并带星光的姿态）后停住
 */
withDefaults(defineProps<{
  state?: 'locked' | 'claimable' | 'claimed'
  opening?: boolean
}>(), {
  state: 'claimed',
  opening: false,
})
</script>

<template>
  <div class="chest" :class="[state, { opening }]">
    <span class="glow"></span>
    <span class="sprite"></span>
  </div>
</template>

<style scoped>
.chest {
  position: relative;
  width: 1em;
  height: 1em;
  font-size: 56px;
  transition: filter 0.3s;
}

/* 精灵图按 4×4 网格切：background-size 400%，第 n 帧的位置是 (n%4, n/4) */
.sprite {
  position: absolute;
  inset: 0;
  background-image: url('/checkin/chest-sprite.png');
  background-repeat: no-repeat;
  background-size: 400% 400%;
  background-position: 0 0;
  image-rendering: pixelated;
}

.glow {
  position: absolute;
  left: 50%;
  top: 55%;
  width: 2.1em;
  height: 2.1em;
  transform: translate(-50%, -50%);
  background: radial-gradient(circle, rgba(255, 200, 70, 0.6), rgba(255, 200, 70, 0) 68%);
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.3s;
}

/* ── 状态 ── */
.locked .sprite {
  filter: saturate(0.35) brightness(0.82) drop-shadow(0 3px 5px rgba(46, 28, 6, 0.35));
  opacity: 0.82;
}

.claimed .sprite {
  filter: saturate(0.3) brightness(0.9) drop-shadow(0 3px 5px rgba(46, 28, 6, 0.3));
  opacity: 0.72;
}

.claimable .sprite {
  filter: drop-shadow(0 0 0.12em rgba(255, 206, 84, 0.9)) drop-shadow(0 4px 6px rgba(46, 28, 6, 0.35));
}

.claimable .glow {
  opacity: 1;
  animation: glow-pulse 2.2s ease-in-out infinite;
}

/* ── 开箱：0→10 帧（闭合 → 完全打开 + 星光） ── */
.opening .sprite {
  animation: chest-open 0.95s steps(1, end) forwards;
}

.opening .glow {
  opacity: 1;
  animation: glow-pulse 0.6s ease-in-out infinite;
}

@keyframes chest-open {
  0% { background-position: 0% 0%; }
  10% { background-position: 33.333% 0%; }
  20% { background-position: 66.667% 0%; }
  30% { background-position: 100% 0%; }
  40% { background-position: 0% 33.333%; }
  50% { background-position: 33.333% 33.333%; }
  60% { background-position: 66.667% 33.333%; }
  70% { background-position: 100% 33.333%; }
  80% { background-position: 0% 66.667%; }
  90% { background-position: 33.333% 66.667%; }
  100% { background-position: 66.667% 66.667%; }
}

@keyframes glow-pulse {
  0%,
  100% {
    opacity: 0.7;
    transform: translate(-50%, -50%) scale(1);
  }
  50% {
    opacity: 1;
    transform: translate(-50%, -50%) scale(1.12);
  }
}
</style>
