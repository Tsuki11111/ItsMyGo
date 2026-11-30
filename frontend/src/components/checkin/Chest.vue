<script setup lang="ts">
/**
 * 宝箱：内联 SVG 卡通金箱，和招财树插画同一套配色（木纹 + 金色包边 + 红绳结）。
 *
 * - 静止时闭合；locked 降饱和变暗、claimable 金色光晕 + 呼吸、claimed 褪色
 * - opening 时箱盖沿左侧铰链翻开，箱内金光迸发、星星飞出
 */
withDefaults(defineProps<{
  state?: 'locked' | 'claimable' | 'claimed'
  opening?: boolean
}>(), {
  state: 'claimed',
  opening: false,
})

// 同一页面会渲染多个宝箱，SVG 内的渐变 id 必须唯一，否则会引用到别的实例
let seq = 0
const uid = `chest-${++seq}`
const gid = (name: string) => `${uid}-${name}`

/** 五角星，用于开盖时飞出的星光 */
const star = 'M0 -9 L2.1 -2.8 L8.5 -2.8 L3.4 1.1 L5.3 7.3 L0 3.4 L-5.3 7.3 L-3.4 1.1 L-8.5 -2.8 L-2.1 -2.8 Z'
</script>

<template>
  <div class="chest" :class="[state, { opening }]">
    <svg class="art" viewBox="0 0 100 100" aria-hidden="true">
      <defs>
        <linearGradient :id="gid('gold')" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color="#ffe9a6" />
          <stop offset="0.45" stop-color="#f6c94f" />
          <stop offset="1" stop-color="#d28f24" />
        </linearGradient>
        <linearGradient :id="gid('wood')" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color="#d99a58" />
          <stop offset="1" stop-color="#a3632e" />
        </linearGradient>
        <linearGradient :id="gid('red')" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0" stop-color="#f0655a" />
          <stop offset="1" stop-color="#b32f28" />
        </linearGradient>
        <radialGradient :id="gid('glow')" cx="0.5" cy="0.5" r="0.5">
          <stop offset="0" stop-color="#fff3c2" stop-opacity="0.95" />
          <stop offset="0.55" stop-color="#ffd862" stop-opacity="0.5" />
          <stop offset="1" stop-color="#ffd862" stop-opacity="0" />
        </radialGradient>
        <radialGradient :id="gid('beam')" cx="0.5" cy="0.75" r="0.65">
          <stop offset="0" stop-color="#fffbe6" stop-opacity="0.95" />
          <stop offset="1" stop-color="#ffe58c" stop-opacity="0" />
        </radialGradient>
      </defs>

      <!-- 可领取 / 开盖时的光晕 -->
      <ellipse class="halo" cx="50" cy="56" rx="50" ry="40" :fill="`url(#${gid('glow')})`" />

      <!-- 开盖后从箱内升起的光柱与星光 -->
      <g class="burst">
        <ellipse class="beam" cx="50" cy="28" rx="27" ry="30" :fill="`url(#${gid('beam')})`" />
        <g transform="translate(50 10)"><path class="spark s1" :d="star" /></g>
        <g transform="translate(28 16) scale(0.62)"><path class="spark s2" :d="star" /></g>
        <g transform="translate(72 18) scale(0.5)"><path class="spark s3" :d="star" /></g>
      </g>

      <!-- 箱体 -->
      <path
        class="body"
        d="M16 50 Q16 46 20 46 H80 Q84 46 84 50 V79 Q84 90 73 90 H27 Q16 90 16 79 Z"
        :fill="`url(#${gid('wood')})`"
        stroke="#7c451d"
        stroke-width="1.6"
      />
      <path class="plank" d="M19 64 H81 M19 74 H81" stroke="#8a5124" stroke-width="1.1" opacity="0.5" />
      <rect x="26" y="46" width="7" height="44" :fill="`url(#${gid('gold')})`" stroke="#a86f1c" stroke-width="1" />
      <rect x="67" y="46" width="7" height="44" :fill="`url(#${gid('gold')})`" stroke="#a86f1c" stroke-width="1" />
      <rect x="16" y="82" width="68" height="8" :fill="`url(#${gid('gold')})`" stroke="#a86f1c" stroke-width="1" />

      <!-- 锁扣 -->
      <rect x="43.5" y="56" width="13" height="15" rx="2.5" :fill="`url(#${gid('gold')})`" stroke="#a86f1c" stroke-width="1.1" />
      <circle cx="50" cy="61.5" r="2.1" fill="#6d3a12" />
      <rect x="49" y="61.5" width="2" height="5" rx="1" fill="#6d3a12" />

      <!-- 开后箱口透出的光 -->
      <ellipse class="inner-glow" cx="50" cy="48" rx="27" ry="6" fill="#ffecac" />

      <!-- 箱盖：铰链在左下角，开盖时整块翻开 -->
      <g class="lid">
        <path
          d="M14 48 Q14 20 50 20 Q86 20 86 48 Z"
          :fill="`url(#${gid('gold')})`"
          stroke="#a86f1c"
          stroke-width="1.6"
        />
        <rect x="14" y="42" width="72" height="6" :fill="`url(#${gid('gold')})`" stroke="#a86f1c" stroke-width="1" />
        <rect x="46" y="20.5" width="8" height="27.5" :fill="`url(#${gid('gold')})`" stroke="#a86f1c" stroke-width="1" />
        <ellipse cx="36" cy="30" rx="12" ry="5" fill="#fff" opacity="0.32" transform="rotate(-14 36 30)" />

        <!-- 红绳结（系在箱盖上，跟着盖子一起翻开） -->
        <g :fill="`url(#${gid('red')})`" stroke="#8f211b" stroke-width="0.8">
          <path d="M50 20 C44 13 36 13 36 20 C36 25 44 25 50 20 Z" />
          <path d="M50 20 C56 13 64 13 64 20 C64 25 56 25 50 20 Z" />
          <circle cx="50" cy="20" r="3.2" />
          <path d="M47 23 C44 28 42 31 40 34 M53 23 C56 28 58 31 60 34" fill="none" stroke="#b32f28" stroke-width="2.2" stroke-linecap="round" />
        </g>
      </g>
    </svg>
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

.art {
  display: block;
  width: 100%;
  height: 100%;
  overflow: visible;
}

.halo,
.burst {
  opacity: 0;
  pointer-events: none;
}

/* ── 状态 ── */
.locked .art {
  filter: saturate(0.45) brightness(0.86) drop-shadow(0 3px 4px rgba(46, 28, 6, 0.28));
  opacity: 0.88;
}

.claimed .art {
  filter: saturate(0.4) brightness(0.94) drop-shadow(0 3px 4px rgba(46, 28, 6, 0.24));
  opacity: 0.78;
}

.claimable .art {
  filter: drop-shadow(0 0 0.1em rgba(255, 206, 84, 0.9)) drop-shadow(0 4px 6px rgba(46, 28, 6, 0.3));
}

.claimable .halo {
  opacity: 1;
  transform-box: fill-box;
  transform-origin: center;
  animation: halo-pulse 2.2s ease-in-out infinite;
}

.inner-glow {
  opacity: 0;
  transition: opacity 0.3s 0.15s;
}

.locked .inner-glow,
.claimed .inner-glow {
  opacity: 0;
}

.opening .inner-glow {
  opacity: 1;
}

/* ── 开盖 ── */
.lid {
  transform-box: fill-box;
  transform-origin: 10% 92%;
  transition: transform 0.5s cubic-bezier(0.22, 1, 0.36, 1);
}

.opening .lid {
  transform: rotate(-104deg);
}

.opening .halo {
  opacity: 1;
  animation: halo-pulse 0.8s ease-in-out infinite;
}

.opening .burst {
  opacity: 1;
}

.opening .beam {
  transform-box: fill-box;
  transform-origin: 50% 100%;
  animation: beam-rise 0.7s 0.28s ease-out both;
}

.opening .spark {
  transform-box: fill-box;
  transform-origin: center;
  animation: spark-fly 0.9s 0.45s ease-out both;
}

.opening .s2 {
  animation-delay: 0.55s;
}

.opening .s3 {
  animation-delay: 0.65s;
}

@keyframes halo-pulse {
  0%,
  100% {
    opacity: 0.6;
    transform: scale(0.96);
  }
  50% {
    opacity: 1;
    transform: scale(1.06);
  }
}

@keyframes beam-rise {
  from {
    opacity: 0;
    transform: scale(0.25, 0.05);
  }
  to {
    opacity: 1;
    transform: scale(1, 1);
  }
}

@keyframes spark-fly {
  0% {
    opacity: 0;
    transform: translateY(6px) scale(0.3);
  }
  35% {
    opacity: 1;
  }
  100% {
    opacity: 0;
    transform: translateY(-26px) scale(1);
  }
}
</style>
