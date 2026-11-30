<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createAdminCoupon,
  fetchAdminCoupons,
  fetchAdminMerchants,
  updateAdminCoupon,
} from '@/api/admin'
import type { AdminMerchantView, Coupon } from '@/api/types'
import { couponRuleText } from '@/utils/coupon'

const rows = ref<Coupon[]>([])
const merchants = ref<AdminMerchantView[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const enabled = ref<boolean | ''>('')
const keyword = ref('')
const merchantId = ref<number | null>(null)
const loading = ref(false)

const dialogVisible = ref(false)
const editing = ref<Coupon | null>(null)
const saving = ref(false)
const formRef = ref<FormInstance>()

const form = reactive({
  name: '',
  discountType: 'AMOUNT' as 'AMOUNT' | 'RATE',
  thresholdAmount: 0,
  discountAmount: 0,
  discountRate: 0.7,
  totalCount: 100,
  validFrom: '',
  validTo: '',
  enabled: true,
  merchantId: null as number | null,
})

const rules: FormRules = {
  name: [{ required: true, message: '请输入券名称', trigger: 'blur' }],
  validFrom: [{ required: true, message: '请选择开始时间', trigger: 'change' }],
  validTo: [{ required: true, message: '请选择结束时间', trigger: 'change' }],
}

async function load() {
  loading.value = true
  try {
    const result = await fetchAdminCoupons({
      page: page.value,
      size: size.value,
      enabled: enabled.value === '' ? undefined : enabled.value,
      keyword: keyword.value.trim() || undefined,
      merchantId: merchantId.value ?? undefined,
    })
    rows.value = result.records
    total.value = result.total
  } finally {
    loading.value = false
  }
}

async function loadMerchants() {
  const result = await fetchAdminMerchants({ page: 1, size: 100 })
  merchants.value = result.records
}

function search() {
  page.value = 1
  load()
}

function reset() {
  enabled.value = ''
  keyword.value = ''
  merchantId.value = null
  page.value = 1
  load()
}

function onPageChange(next: number) {
  page.value = next
  load()
}

function onSizeChange(next: number) {
  size.value = next
  page.value = 1
  load()
}

function openCreate() {
  editing.value = null
  const now = new Date()
  const weekLater = new Date(now.getTime() + 7 * 24 * 3600 * 1000)
  Object.assign(form, {
    name: '',
    discountType: 'AMOUNT',
    thresholdAmount: 0,
    discountAmount: 10,
    discountRate: 0.7,
    totalCount: 100,
    validFrom: toLocal(now),
    validTo: toLocal(weekLater),
    enabled: true,
    merchantId: null,
  })
  dialogVisible.value = true
}

function openEdit(row: Coupon) {
  editing.value = row
  Object.assign(form, {
    name: row.name,
    discountType: row.discountType ?? 'AMOUNT',
    thresholdAmount: row.thresholdAmount,
    discountAmount: row.discountAmount,
    discountRate: row.discountRate ?? 0.7,
    totalCount: row.totalCount,
    validFrom: row.validFrom,
    validTo: row.validTo,
    enabled: row.status === 1,
    merchantId: row.merchantId ?? null,
  })
  dialogVisible.value = true
}

function toLocal(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

async function submit() {
  if (!formRef.value) return
  try {
    await formRef.value.validate()
  } catch {
    return
  }

  const payload = {
    name: form.name.trim(),
    discountType: form.discountType,
    thresholdAmount: form.thresholdAmount,
    discountAmount: form.discountType === 'RATE' ? 0 : form.discountAmount,
    discountRate: form.discountType === 'RATE' ? form.discountRate : null,
    totalCount: form.totalCount,
    validFrom: form.validFrom,
    validTo: form.validTo,
    enabled: form.enabled,
    merchantId: form.merchantId,
  }

  saving.value = true
  try {
    if (editing.value) {
      await updateAdminCoupon(editing.value.id, payload)
      ElMessage.success('优惠券已更新')
    } else {
      await createAdminCoupon(payload)
      ElMessage.success('优惠券已创建')
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function toggleStatus(row: Coupon, value: boolean) {
  await updateAdminCoupon(row.id, {
    name: row.name,
    discountType: row.discountType ?? 'AMOUNT',
    thresholdAmount: row.thresholdAmount,
    discountAmount: row.discountAmount,
    discountRate: row.discountRate,
    totalCount: row.totalCount,
    validFrom: row.validFrom,
    validTo: row.validTo,
    enabled: value,
    merchantId: row.merchantId,
  })
  ElMessage.success(value ? '优惠券已启用' : '优惠券已停用')
  await load()
}

function onStatusChange(row: Coupon, value: string | number | boolean) {
  toggleStatus(row, Boolean(value))
}

function formatTime(value: string): string {
  return value.replace('T', ' ').slice(0, 16)
}

onMounted(async () => {
  await loadMerchants()
  await load()
})
</script>

<template>
  <div class="admin-page">
    <div class="page-head">
      <h2>优惠券管理</h2>
      <el-button type="primary" @click="openCreate">新增优惠券</el-button>
    </div>

    <div class="filters">
      <el-select
        v-model="merchantId"
        clearable
        filterable
        placeholder="全部店铺"
        style="width: 180px"
        @change="search"
      >
        <el-option
          v-for="merchant in merchants"
          :key="merchant.id"
          :label="merchant.name"
          :value="merchant.id"
        />
      </el-select>
      <el-select v-model="enabled" clearable placeholder="全部状态" style="width: 140px">
        <el-option label="启用" :value="true" />
        <el-option label="停用" :value="false" />
      </el-select>
      <el-input
        v-model="keyword"
        placeholder="搜索券名称"
        clearable
        style="width: 220px"
        @keyup.enter="search"
        @clear="search"
      />
      <el-button type="primary" @click="search">查询</el-button>
      <el-button @click="reset">重置</el-button>
    </div>

    <el-table v-loading="loading" :data="rows" border>
      <el-table-column prop="id" label="ID" width="70" align="center" />
      <el-table-column label="归属" width="130">
        <template #default="{ row }">
          <el-tag :type="row.merchantId ? 'primary' : 'success'" size="small">
            {{ row.merchantId ? merchants.find((m) => m.id === row.merchantId)?.name ?? `#${row.merchantId}` : '平台券' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="name" label="券名称" min-width="160" />
      <el-table-column label="优惠内容" width="190">
        <template #default="{ row }">
          <el-tag :type="row.discountType === 'RATE' ? 'warning' : 'primary'" size="small">
            {{ row.discountType === 'RATE' ? '折扣券' : '满减券' }}
          </el-tag>
          <span class="rule-text">{{ couponRuleText(row) }}</span>
        </template>
      </el-table-column>
      <el-table-column label="领取情况" width="120" align="center">
        <template #default="{ row }">{{ row.claimedCount }} / {{ row.totalCount }}</template>
      </el-table-column>
      <el-table-column label="有效期" width="220">
        <template #default="{ row }">
          {{ formatTime(row.validFrom) }} ~ {{ formatTime(row.validTo) }}
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90" align="center">
        <template #default="{ row }">
          <el-switch
            :model-value="row.status === 1"
            @change="onStatusChange(row, $event)"
          />
        </template>
      </el-table-column>
      <el-table-column label="操作" width="100" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
        </template>
      </el-table-column>
      <template #empty>
        <EmptyState description="还没有优惠券" />
      </template>
    </el-table>

    <div class="pager">
      <el-pagination
        :current-page="page"
        :page-size="size"
        :total="total"
        :page-sizes="[10, 20, 50]"
        layout="total, sizes, prev, pager, next"
        @current-change="onPageChange"
        @size-change="onSizeChange"
      />
    </div>

    <el-dialog
      v-model="dialogVisible"
      :title="editing ? '编辑优惠券' : '新增优惠券'"
      width="520px"
      :close-on-click-modal="false"
    >
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="券名称" prop="name">
          <el-input v-model="form.name" maxlength="64" />
        </el-form-item>
        <el-form-item label="归属">
          <el-select
            v-model="form.merchantId"
            clearable
            filterable
            placeholder="平台券（留空）"
            style="width: 260px"
            :disabled="editing !== null && editing.claimedCount > 0"
          >
            <el-option
              v-for="merchant in merchants"
              :key="merchant.id"
              :label="merchant.name"
              :value="merchant.id"
            />
          </el-select>
          <span class="hint">留空=平台券；选择店铺=店铺券</span>
        </el-form-item>
        <el-form-item label="券类型">
          <el-radio-group
            v-model="form.discountType"
            :disabled="editing !== null && editing.claimedCount > 0"
          >
            <el-radio-button value="AMOUNT">满减券</el-radio-button>
            <el-radio-button value="RATE">折扣券</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="使用门槛">
          <el-input-number v-model="form.thresholdAmount" :min="0" :precision="2" />
          <span class="hint">满多少可用，0 表示无门槛</span>
        </el-form-item>
        <el-form-item v-if="form.discountType === 'AMOUNT'" label="减免金额">
          <el-input-number v-model="form.discountAmount" :min="0.01" :precision="2" />
        </el-form-item>
        <el-form-item v-else label="折扣率">
          <el-input-number v-model="form.discountRate" :min="0.1" :max="1" :step="0.05" :precision="2" />
          <span class="hint">0.70 = 7 折；按店铺小计打折，与满减券二选一</span>
        </el-form-item>
        <el-form-item label="发放总量">
          <el-input-number v-model="form.totalCount" :min="editing ? editing.claimedCount : 1" />
          <span v-if="editing" class="hint">已领取 {{ editing.claimedCount }} 张</span>
        </el-form-item>
        <el-form-item label="开始时间" prop="validFrom">
          <el-date-picker
            v-model="form.validFrom"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择开始时间"
          />
        </el-form-item>
        <el-form-item label="结束时间" prop="validTo">
          <el-date-picker
            v-model="form.validTo"
            type="datetime"
            value-format="YYYY-MM-DDTHH:mm:ss"
            placeholder="选择结束时间"
          />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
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

.filters {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}

.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.hint {
  margin-left: 12px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.rule-text {
  margin-left: 8px;
  font-size: 12px;
  color: var(--el-text-color-regular);
}
</style>
