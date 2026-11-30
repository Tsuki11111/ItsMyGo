<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  fetchAdminCheckinChests,
  fetchAdminCoupons,
  updateAdminCheckinChest,
} from '@/api/admin'
import type {
  CheckinChestAdminView,
  CheckinChestRewardPayload,
  Coupon,
} from '@/api/types'

const rows = ref<CheckinChestAdminView[]>([])
const coupons = ref<Coupon[]>([])
const loading = ref(false)
const dialogVisible = ref(false)
const editing = ref<CheckinChestAdminView | null>(null)
const saving = ref(false)

const form = reactive({
  energyThreshold: 50,
  enabled: true,
  rewards: [] as CheckinChestRewardPayload[],
})

/** 宝箱是全局配置，只允许选平台券（店铺券只在该店生效，放进全局宝箱不合理） */
const platformCoupons = computed(() => coupons.value.filter((coupon) => coupon.merchantId == null))

const dialogTitle = computed(() =>
  editing.value ? `编辑宝箱 · 第 ${editing.value.level} 档` : '编辑宝箱',
)

async function load() {
  loading.value = true
  try {
    rows.value = await fetchAdminCheckinChests()
  } finally {
    loading.value = false
  }
}

async function loadCoupons() {
  const result = await fetchAdminCoupons({ page: 1, size: 100 })
  coupons.value = result.records
}

function openEdit(row: CheckinChestAdminView) {
  editing.value = row
  form.energyThreshold = row.energyThreshold
  form.enabled = row.enabled
  form.rewards = row.rewards.map((reward) => ({
    rewardType: reward.rewardType,
    couponId: reward.couponId,
    amount: reward.amount,
  }))
  dialogVisible.value = true
}

function addReward() {
  if (form.rewards.length >= 5) return
  form.rewards.push({ rewardType: 'LOTTERY_CHANCE', couponId: null, amount: 1 })
}

function removeReward(index: number) {
  form.rewards.splice(index, 1)
}

function onRewardTypeChange(reward: CheckinChestRewardPayload) {
  if (reward.rewardType === 'COUPON') {
    reward.amount = 1
    reward.couponId = platformCoupons.value[0]?.id ?? null
  } else {
    reward.couponId = null
  }
}

async function submit() {
  if (!editing.value) return
  if (form.rewards.length === 0) {
    ElMessage.warning('至少配置一条奖励')
    return
  }
  const couponReward = form.rewards.find((reward) =>
    reward.rewardType === 'COUPON' && !reward.couponId)
  if (couponReward) {
    ElMessage.warning('券类奖励必须选择优惠券')
    return
  }

  saving.value = true
  try {
    await updateAdminCheckinChest(editing.value.id, {
      energyThreshold: form.energyThreshold,
      enabled: form.enabled,
      rewards: form.rewards.map((reward) => ({
        rewardType: reward.rewardType,
        couponId: reward.rewardType === 'COUPON' ? reward.couponId : null,
        amount: reward.amount,
      })),
    })
    ElMessage.success('宝箱配置已保存')
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

function rewardSummary(row: CheckinChestAdminView): string {
  return row.rewards
    .map((reward) => {
      if (reward.rewardType === 'COUPON') {
        return `${reward.couponName ?? `券 #${reward.couponId}`} ×${reward.amount}`
      }
      return `抽奖机会 ×${reward.amount}`
    })
    .join(' + ')
}

onMounted(async () => {
  await Promise.all([load(), loadCoupons()])
})
</script>

<template>
  <div class="admin-page">
    <div class="page-head">
      <div>
        <h2>签到宝箱</h2>
        <p class="page-sub">全局 5 档招财树宝箱；顾客每月每个宝箱只能领一次，能量按自然月累计</p>
      </div>
    </div>

    <el-table v-loading="loading" :data="rows" border>
      <el-table-column prop="level" label="档位" width="80" align="center" />
      <el-table-column prop="energyThreshold" label="所需能量" width="110" align="center" />
      <el-table-column label="奖励" min-width="320">
        <template #default="{ row }">
          <span class="reward-summary">{{ rewardSummary(row) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100" align="center">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" size="small">
            {{ row.enabled ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="100" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState description="还没有宝箱配置" />
      </template>
    </el-table>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogTitle"
      width="620px"
      :close-on-click-modal="false"
    >
      <el-form label-width="100px">
        <el-form-item label="所需能量">
          <el-input-number v-model="form.energyThreshold" :min="1" :step="10" />
          <span class="hint">本月累计能量达到该值即可开启</span>
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
          <span class="hint">停用后顾客端不展示该宝箱</span>
        </el-form-item>

        <el-form-item label="奖励">
          <div class="reward-editor">
            <div
              v-for="(reward, index) in form.rewards"
              :key="index"
              class="reward-row"
            >
              <el-select
                v-model="reward.rewardType"
                style="width: 150px"
                @change="onRewardTypeChange(reward)"
              >
                <el-option label="优惠券" value="COUPON" />
                <el-option label="抽奖机会" value="LOTTERY_CHANCE" />
              </el-select>

              <el-select
                v-if="reward.rewardType === 'COUPON'"
                v-model="reward.couponId"
                filterable
                placeholder="选择平台券"
                style="width: 240px"
              >
                <el-option
                  v-for="coupon in platformCoupons"
                  :key="coupon.id"
                  :label="coupon.name"
                  :value="coupon.id"
                />
              </el-select>
              <span v-else class="reward-placeholder">幸运转盘可用</span>

              <el-input-number
                v-model="reward.amount"
                :min="1"
                :max="99"
                :disabled="reward.rewardType === 'COUPON'"
                style="width: 110px"
              />
              <el-button link type="danger" @click="removeReward(index)">删除</el-button>
            </div>

            <el-button link type="primary" :disabled="form.rewards.length >= 5" @click="addReward">
              + 添加奖励
            </el-button>
            <p class="hint block">券类奖励每次发 1 张；抽奖机会可配置多次，签到宝箱发放的机会所有抽奖活动通用</p>
          </div>
        </el-form-item>
      </el-form>

      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.admin-page {
  background: #fff;
  padding: 20px;
  border-radius: var(--radius-sm);
}

.page-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

.page-head h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
}

.page-sub {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.reward-summary {
  font-size: 13px;
}

.reward-editor {
  width: 100%;
}

.reward-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}

.reward-placeholder {
  width: 240px;
  padding-left: 4px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.hint {
  margin-left: 12px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.hint.block {
  display: block;
  margin: 6px 0 0;
}
</style>
