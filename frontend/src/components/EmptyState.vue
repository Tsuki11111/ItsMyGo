<script setup lang="ts">
/**
 * 品牌空状态：粉色礼物盒插画 + 说明文字 + 可选操作。
 *
 * 全局注册（main.ts），模板里直接用 `<EmptyState description="..." />`，
 * 通过 `size` 适配表格内的小号场景（≤64 自动收紧间距）。
 */
withDefaults(defineProps<{
  description?: string
  size?: number
}>(), {
  description: '暂无数据',
  size: 104,
})
</script>

<template>
  <div class="empty-state" :class="{ compact: size <= 64 }">
    <svg
      class="art"
      viewBox="0 0 120 120"
      :style="{ width: `${size}px`, height: `${size}px` }"
      aria-hidden="true"
    >
      <ellipse cx="60" cy="107" rx="30" ry="6" fill="#f6dbe6" />
      <rect x="30" y="54" width="60" height="44" rx="10" fill="#fff" stroke="#f0c0d2" stroke-width="2" />
      <rect x="26" y="44" width="68" height="14" rx="7" fill="#ffe4ef" stroke="#f0c0d2" stroke-width="2" />
      <rect x="52" y="44" width="16" height="54" fill="#f3a9c1" />
      <path d="M60 44 C50 30 36 33 41 43 C45 50 55 47 60 44 Z" fill="#e8638f" opacity="0.85" />
      <path d="M60 44 C70 30 84 33 79 43 C75 50 65 47 60 44 Z" fill="#e8638f" opacity="0.85" />
      <circle cx="60" cy="44" r="4" fill="#b23b63" />
      <path d="M93 26 l2 5 5 2 -5 2 -2 5 -2 -5 -5 -2 5 -2 z" fill="#f3b7cc" />
      <path d="M27 22 l1.6 4 4 1.6 -4 1.6 -1.6 4 -1.6 -4 -4 -1.6 4 -1.6 z" fill="#f7d3e0" />
    </svg>
    <p class="text">{{ description }}</p>
    <div v-if="$slots.default" class="actions">
      <slot />
    </div>
  </div>
</template>

<style scoped>
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 10px;
  padding: 22px 16px 26px;
  text-align: center;
}

.art {
  flex: none;
}

.text {
  margin: 0;
  font-size: 13px;
  color: var(--c-text-2);
}

.actions {
  margin-top: 4px;
}

.empty-state.compact {
  gap: 6px;
  padding: 10px 8px 12px;
}

.empty-state.compact .text {
  font-size: 12px;
}
</style>
