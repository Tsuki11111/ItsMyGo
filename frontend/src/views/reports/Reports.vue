<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { fetchAdminMerchants } from '@/api/admin'
import { exportReport, fetchReport, type ReportScope } from '@/api/reports'
import { usePermissionStore } from '@/stores/permission'
import type {
  AdminMerchantView,
  ReportFormat,
  ReportQuery,
  ReportView,
} from '@/api/types'

const route = useRoute()
const permissionStore = usePermissionStore()

const scope = computed<ReportScope>(() =>
  route.path.startsWith('/admin') ? 'admin' : 'merchant',
)
const isAdmin = computed(() => scope.value === 'admin')

const ALL_TABS = [
  { key: 'sales-summary', label: '销售汇总' },
  { key: 'product-sales', label: '商品销售' },
  { key: 'merchant-summary', label: '商户经营' },
  { key: 'after-sales-summary', label: '售后汇总' },
]
const tabs = computed(() =>
  isAdmin.value ? ALL_TABS : ALL_TABS.filter((tab) => tab.key !== 'merchant-summary'),
)

const activeType = ref('sales-summary')
const dateRange = ref<[string, string]>(defaultRange())
const merchantId = ref<number>()
const groupBy = ref<'day' | 'merchant'>('day')
const merchants = ref<AdminMerchantView[]>([])
const data = ref<ReportView | null>(null)
const loading = ref(false)
const exporting = ref<ReportFormat | null>(null)

const canExport = computed(
  () => !isAdmin.value || permissionStore.has('admin:report:export'),
)
const showMerchantFilter = computed(
  () =>
    isAdmin.value
    && activeType.value !== 'merchant-summary'
    && !(activeType.value === 'after-sales-summary' && groupBy.value === 'merchant'),
)
const showGroupBy = computed(
  () => activeType.value === 'after-sales-summary' && isAdmin.value,
)
const previewCount = computed(() =>
  data.value ? Math.min(data.value.rows.length, 200) : 0,
)

function pad(value: number): string {
  return String(value).padStart(2, '0')
}

function formatDate(date: Date): string {
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
}

function defaultRange(): [string, string] {
  const end = new Date()
  const start = new Date()
  start.setDate(end.getDate() - 29)
  return [formatDate(start), formatDate(end)]
}

function buildQuery(): ReportQuery | null {
  const range = dateRange.value
  if (!range || range.length !== 2 || !range[0] || !range[1]) {
    ElMessage.warning('请选择日期范围')
    return null
  }
  const query: ReportQuery = { dateFrom: range[0], dateTo: range[1] }
  if (showMerchantFilter.value && merchantId.value) {
    query.merchantId = merchantId.value
  }
  if (activeType.value === 'after-sales-summary') {
    query.groupBy = groupBy.value
  }
  return query
}

async function load() {
  const query = buildQuery()
  if (!query) {
    return
  }
  loading.value = true
  try {
    data.value = await fetchReport(scope.value, activeType.value, query)
  } catch {
    data.value = null
  } finally {
    loading.value = false
  }
}

async function doExport(format: ReportFormat) {
  if (!canExport.value) {
    return
  }
  const query = buildQuery()
  if (!query) {
    return
  }
  exporting.value = format
  try {
    await exportReport(scope.value, activeType.value, query, format)
  } finally {
    exporting.value = null
  }
}

async function loadMerchants() {
  if (!isAdmin.value) {
    return
  }
  try {
    const page = await fetchAdminMerchants({ page: 1, size: 200 })
    merchants.value = page.records
  } catch {
    merchants.value = []
  }
}

function onTabChange() {
  if (!tabs.value.some((tab) => tab.key === activeType.value)) {
    activeType.value = tabs.value[0].key
  }
  data.value = null
  void load()
}

function display(value: string | number | null | undefined, header: string): string {
  if (value === null || value === undefined || value === '') {
    return '—'
  }
  if (typeof value === 'number' && /额|价|金额/.test(header)) {
    return value.toFixed(2)
  }
  return String(value)
}

/** 改了筛选条件但还没点查询时，导出按钮要禁用，避免导出条件与预览不一致 */
watch([dateRange, merchantId, groupBy], () => {
  data.value = null
}, { deep: true })

onMounted(() => {
  void loadMerchants()
  void load()
})
</script>

<template>
  <div class="report-page">
    <div class="page-head">
      <div>
        <h2>数据报表</h2>
        <p class="page-desc">按筛选条件预览，导出 CSV 或 Excel</p>
      </div>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </div>

    <el-tabs v-model="activeType" class="report-tabs" @tab-change="onTabChange">
      <el-tab-pane
        v-for="tab in tabs"
        :key="tab.key"
        :label="tab.label"
        :name="tab.key"
      />
    </el-tabs>

    <div class="filter-bar">
      <el-date-picker
        v-model="dateRange"
        type="daterange"
        unlink-panels
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        value-format="YYYY-MM-DD"
        :clearable="false"
        class="date-picker"
      />
      <el-select
        v-if="showMerchantFilter"
        v-model="merchantId"
        clearable
        filterable
        placeholder="全部店铺"
        class="merchant-select"
      >
        <el-option
          v-for="merchant in merchants"
          :key="merchant.id"
          :label="merchant.name"
          :value="merchant.id"
        />
      </el-select>
      <el-radio-group v-if="showGroupBy" v-model="groupBy" @change="load">
        <el-radio-button label="day">按日</el-radio-button>
        <el-radio-button label="merchant">按店铺</el-radio-button>
      </el-radio-group>
      <el-button type="primary" @click="load">查询</el-button>
      <div class="spacer" />
      <el-button
        v-if="canExport"
        :disabled="!data"
        :loading="exporting === 'csv'"
        @click="doExport('csv')"
      >
        导出 CSV
      </el-button>
      <el-button
        v-if="canExport"
        :disabled="!data"
        :loading="exporting === 'xlsx'"
        @click="doExport('xlsx')"
      >
        导出 Excel
      </el-button>
    </div>
    <p v-if="!canExport" class="hint">当前账号没有报表导出权限。</p>

    <div v-loading="loading" class="panel">
      <div class="panel-head">
        <h3>{{ data?.title || '报表' }}</h3>
        <span v-if="data" class="muted">
          共 {{ data.totalRows }} 行 · 预览前 {{ previewCount }} 行 · 单次导出最多 5000 行
          <el-tag v-if="data.truncated" type="warning" size="small">已达导出上限</el-tag>
        </span>
      </div>
      <el-table
        v-if="data && data.rows.length"
        :data="data.rows"
        border
        size="small"
      >
        <el-table-column
          v-for="(header, index) in data.headers"
          :key="index"
          :label="header"
          min-width="110"
        >
          <template #default="{ row }">{{ display(row[index], header) }}</template>
        </el-table-column>
      </el-table>
      <EmptyState
        v-else-if="data"
        description="当前条件下没有数据"
        :size="60"
      />
    </div>
  </div>
</template>

<style scoped>
.report-page {
  min-height: 320px;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  margin-bottom: 8px;
}

.page-head h2 {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
}

.page-desc {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

/* 页签只当分段控件用，表格在下面统一渲染 */
.report-tabs :deep(.el-tabs__content) {
  display: none;
}

.filter-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-bottom: 14px;
}

.date-picker {
  width: 260px;
}

.merchant-select {
  width: 190px;
}

.spacer {
  flex: 1;
}

.panel {
  padding: 16px;
  background: #fff;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--radius-sm);
}

.panel-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}

.panel-head h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
}

.muted {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.hint {
  margin: 0 0 12px;
  font-size: 12px;
  color: var(--el-color-warning);
}

@media (max-width: 720px) {
  .date-picker,
  .merchant-select {
    width: 100%;
  }
}
</style>
