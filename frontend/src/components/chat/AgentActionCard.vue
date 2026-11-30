<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { RefreshLeft, Bell, ShoppingCart } from '@element-plus/icons-vue'
import { fetchAddresses } from '@/api/address'
import { fetchProduct } from '@/api/product'
import {
  cancelAgentAction,
  confirmAgentAction,
  reprepareAgentOrder,
  updateAgentOrderDraft,
} from '@/api/agent'
import type {
  Address,
  AgentActionView,
  AgentOrderResult,
  AgentOrderSummary,
  AgentRefundResult,
  AgentRefundSummary,
  AgentUrgeRefundResult,
  AgentUrgeRefundSummary,
  AgentUrgeShipmentResult,
  AgentUrgeShipmentSummary,
  Product,
} from '@/api/types'

type TagType = 'success' | 'info' | 'warning' | 'danger'

const props = defineProps<{ action: AgentActionView }>()
const emit = defineEmits<{ updated: [action: AgentActionView] }>()

const busy = ref(false)
const editing = ref(false)
const saving = ref(false)
const addresses = ref<Address[]>([])
const editAddressId = ref<number | null>(null)
/** 数量按商品+规格为 key，避免跨分组索引错位 */
const editQuantities = ref<Record<string, number>>({})
/** 编辑中选中的 SKU，key 与数量一致，保存时替换原 skuId */
const editSkuIds = ref<Record<string, number>>({})
const productCache = ref<Record<number, Product>>({})
const loadingProducts = ref(false)
const isOrder = computed(() => props.action.type === 'CREATE_ORDER')
const isUrge = computed(() => props.action.type === 'URGE_SHIPMENT')
const isUrgeRefund = computed(() => props.action.type === 'URGE_REFUND')
const isRefund = computed(() => props.action.type === 'APPLY_REFUND')
const pending = computed(() => props.action.status === 'PENDING_CONFIRM')
const canEdit = computed(() => isOrder.value && pending.value && !busy.value && !saving.value)
const canReprepare = computed(() => isOrder.value && !pending.value
  && (props.action.status === 'CANCELLED' || props.action.status === 'EXPIRED'))
const canAct = computed(() => pending.value && !busy.value)
const orderSummary = computed(() => props.action.summary as AgentOrderSummary)
const refundSummary = computed(() => props.action.summary as AgentRefundSummary)
const urgeSummary = computed(() => props.action.summary as AgentUrgeShipmentSummary)
const urgeRefundSummary = computed(() => props.action.summary as AgentUrgeRefundSummary)
const orderResult = computed(() => props.action.result as AgentOrderResult | null)
const refundResult = computed(() => props.action.result as AgentRefundResult | null)
const urgeResult = computed(() => props.action.result as AgentUrgeShipmentResult | null)
const urgeRefundResult = computed(() =>
  props.action.result as AgentUrgeRefundResult | null,
)
const refundAppliedText = computed(() => {
  const raw = urgeRefundSummary.value.refundAppliedAt
  return raw ? raw.replace('T', ' ').slice(0, 16) : '—'
})
const hasPendingPayment = computed(() =>
  !!orderResult.value?.orders.some((order) => order.status === 'PENDING_PAYMENT'),
)

const title = computed(() => {
  if (isUrgeRefund.value) {
    switch (props.action.status) {
      case 'PENDING_CONFIRM':
        return '催退款待确认'
      case 'EXECUTING':
        return '正在提醒商家处理退款'
      case 'SUCCEEDED':
        return '已提醒商家处理退款'
      case 'FAILED':
        return '催退款失败'
      case 'CANCELLED':
        return '催退款已取消'
      case 'EXPIRED':
        return '催退款已过期'
      default:
        return '催退款'
    }
  }
  if (isUrge.value) {
    switch (props.action.status) {
      case 'PENDING_CONFIRM':
        return '催发货待确认'
      case 'EXECUTING':
        return '正在通知商家'
      case 'SUCCEEDED':
        return '已通知商家发货'
      case 'FAILED':
        return '催发货失败'
      case 'CANCELLED':
        return '催发货已取消'
      case 'EXPIRED':
        return '催发货已过期'
      default:
        return '催发货'
    }
  }
  const order = isOrder.value
  switch (props.action.status) {
    case 'PENDING_CONFIRM':
      return order ? '订单待确认' : '退款待确认'
    case 'EXECUTING':
      return order ? '正在下单' : '正在提交退款'
    case 'SUCCEEDED':
      return order ? '订单已创建' : '退款申请已提交'
    case 'FAILED':
      return order ? '下单失败' : '退款提交失败'
    case 'CANCELLED':
      return order ? '订单草稿已取消' : '退款草稿已取消'
    case 'EXPIRED':
      return order ? '订单草稿已过期' : '退款草稿已过期'
    default:
      return order ? '订单' : '退款'
  }
})

const statusText = computed(() => {
  switch (props.action.status) {
    case 'PENDING_CONFIRM':
      return '待确认'
    case 'EXECUTING':
      return '执行中'
    case 'SUCCEEDED':
      return '已完成'
    case 'FAILED':
      return '执行失败'
    case 'CANCELLED':
      return '已取消'
    case 'EXPIRED':
      return '已过期'
    default:
      return props.action.status
  }
})

const statusType = computed<TagType>(() => {
  switch (props.action.status) {
    case 'PENDING_CONFIRM':
      return 'warning'
    case 'SUCCEEDED':
      return 'success'
    case 'FAILED':
      return 'danger'
    default:
      return 'info'
  }
})

const expireText = computed(() => {
  const raw = props.action.expiresAt
  if (!raw) return ''
  return `请在 ${raw.replace('T', ' ').slice(0, 16)} 前确认`
})

async function confirm() {
  if (!canAct.value) return
  busy.value = true
  try {
    const updated = await confirmAgentAction(props.action.actionNo)
    emit('updated', updated)
    if (updated.status === 'SUCCEEDED') {
      ElMessage.success(
        isOrder.value ? '下单成功，请尽快支付'
          : isUrge.value ? '已通知商家发货'
            : '退款申请已提交',
      )
    } else if (updated.status === 'EXPIRED') {
      ElMessage.warning('确认已过期，请重新发起')
    } else if (updated.status === 'FAILED') {
      ElMessage.error(updated.errorMessage || '执行失败，请稍后重试')
    }
  } catch {
    // http.ts 已经弹过业务错误，这里不重复提示
  } finally {
    busy.value = false
  }
}

async function cancel() {
  if (!canAct.value) return
  {
    // 取消是不可逆的作废操作，先让用户二次确认
    try {
      await ElMessageBox.confirm(
        isOrder.value
          ? '取消后这张下单草稿会作废，需要重新让买小购准备才能下单。确定取消吗？'
          : '取消后这张待确认卡片会作废，确定取消吗？',
        isOrder.value ? '取消下单草稿' : '取消待确认操作',
        { type: 'warning', confirmButtonText: '确定取消', cancelButtonText: '再想想' },
      )
    } catch {
      return
    }
  }
  busy.value = true
  try {
    const updated = await cancelAgentAction(props.action.actionNo)
    emit('updated', updated)
    ElMessage.info(isOrder.value ? '已取消，这张下单草稿已作废' : '已取消')
  } catch {
    // 同上
  } finally {
    busy.value = false
  }
}

function qtyKey(item: { productId?: number; skuId?: number }): string {
  return `${item.productId ?? ''}-${item.skuId ?? ''}`
}

async function startEdit() {
  if (!canEdit.value) return
  editing.value = true
  editAddressId.value = orderSummary.value.address?.id ?? null
  editQuantities.value = {}
  editSkuIds.value = {}
  const productIds = new Set<number>()
  for (const group of orderSummary.value.groups) {
    for (const item of group.items) {
      if (item.productId && item.skuId) {
        editQuantities.value[qtyKey(item)] = item.quantity
        editSkuIds.value[qtyKey(item)] = item.skuId
        productIds.add(item.productId)
      }
    }
  }
  try {
    addresses.value = await fetchAddresses()
  } catch {
    addresses.value = []
  }
  loadingProducts.value = true
  try {
    const loaded = await Promise.all([...productIds].map(async (id) => {
      try {
        return [id, await fetchProduct(id)] as const
      } catch {
        return null
      }
    }))
    productCache.value = Object.fromEntries(
      loaded.filter((entry): entry is readonly [number, Product] => entry !== null),
    )
  } finally {
    loadingProducts.value = false
  }
}

function skuOptions(item: { productId?: number }) {
  const product = item.productId ? productCache.value[item.productId] : undefined
  return (product?.skus ?? []).filter((sku) => sku.status === 1)
}

function cancelEdit() {
  editing.value = false
}

async function reprepare() {
  if (!canReprepare.value || busy.value) return
  busy.value = true
  try {
    const updated = await reprepareAgentOrder(props.action.actionNo)
    emit('updated', updated)
    ElMessage.success('已重新生成下单草稿，请核对后确认')
  } catch {
    // http.ts 已提示业务错误
  } finally {
    busy.value = false
  }
}

async function saveEdit() {
  if (saving.value) return
  if (!editAddressId.value) {
    ElMessage.warning('请选择收货地址')
    return
  }
  const items = Object.entries(editQuantities.value).map(([key, quantity]) => {
    const [productId, skuId] = key.split('-').map(Number)
    return { productId, skuId: editSkuIds.value[key] ?? skuId, quantity }
  })
  if (!items.length || items.some((item) => !item.productId || !item.skuId)) {
    ElMessage.warning('这张草稿缺少商品/规格信息，请取消后让买小购重新准备')
    return
  }
  saving.value = true
  try {
    const updated = await updateAgentOrderDraft(props.action.actionNo, {
      addressId: editAddressId.value,
      items,
    })
    emit('updated', updated)
    editing.value = false
    ElMessage.success('草稿已更新，请核对后确认')
  } catch {
    // http.ts 已提示业务错误
  } finally {
    saving.value = false
  }
}
</script>

<template>
  <section class="action-card" :class="{ done: !pending }">
    <header class="action-head">
      <span class="action-icon">
        <el-icon>
          <ShoppingCart v-if="isOrder" />
          <Bell v-else-if="isUrge" />
          <RefreshLeft v-else />
        </el-icon>
      </span>
      <div class="action-title">
        <p class="action-name">{{ title }}</p>
        <p class="action-hint">
          {{ pending ? expireText : statusText }}
        </p>
      </div>
      <el-tag size="small" :type="statusType">{{ statusText }}</el-tag>
    </header>

    <template v-if="isOrder">
      <div v-if="editing" class="address edit-address">
        <el-select v-model="editAddressId" size="small" placeholder="选择收货地址"
                   style="width: 100%">
          <el-option
            v-for="address in addresses"
            :key="address.id"
            :label="`${address.receiver} ${address.phone} ${address.province}${address.city}${address.district}${address.detail}`"
            :value="address.id"
          />
        </el-select>
      </div>
      <div v-else-if="orderSummary.address" class="address">
        <div class="address-line">
          <strong>{{ orderSummary.address.receiver }}</strong>
          <span>{{ orderSummary.address.phone }}</span>
        </div>
        <p>{{ orderSummary.address.address }}</p>
      </div>

      <div class="groups">
        <div
          v-for="group in orderSummary.groups"
          :key="group.merchantId"
          class="group"
        >
          <p class="merchant">{{ group.merchantName || '店铺' }}</p>
          <div
            v-for="(item, index) in group.items"
            :key="index"
            class="line"
          >
            <span class="line-name">
              {{ item.productName }}
              <small v-if="item.specText">（{{ item.specText }}）</small>
              <el-select
                v-if="editing && skuOptions(item).length > 1"
                v-model="editSkuIds[qtyKey(item)]"
                size="small"
                class="sku-select"
                :loading="loadingProducts"
                placeholder="选择规格"
              >
                <el-option
                  v-for="sku in skuOptions(item)"
                  :key="sku.id"
                  :value="sku.id"
                  :label="`${sku.specText || '默认规格'} · ¥${sku.price}${sku.stock < 1 ? ' · 缺货' : ''}`"
                  :disabled="sku.stock < 1"
                />
              </el-select>
            </span>
            <span v-if="editing" class="line-qty">
              <el-input-number
                v-model="editQuantities[qtyKey(item)]"
                size="small"
                :min="1"
                :max="99"
                controls-position="right"
                style="width: 96px"
              />
            </span>
            <span v-else class="line-qty">×{{ item.quantity }}</span>
            <span class="line-price">¥{{ item.subtotal || item.unitPrice }}</span>
          </div>
          <div class="group-total">小计 ¥{{ group.total }}</div>
        </div>
      </div>

      <div class="total-row">
        <span>共 {{ orderSummary.itemCount }} 件</span>
        <span>应付 <strong class="total">¥{{ orderSummary.totalAmount }}</strong></span>
      </div>
      <p v-if="pending" class="note">{{ orderSummary.note }}</p>
    </template>

    <template v-else-if="isUrge">
      <div class="refund-head">
        <span>订单 {{ urgeSummary.orderNo }}</span>
        <el-tag size="small" type="info">{{ urgeSummary.statusLabel }}</el-tag>
      </div>
      <div class="refund-head">
        <span>{{ urgeSummary.merchantName || '店铺' }}</span>
        <span>实付 ¥{{ urgeSummary.totalAmount }}</span>
      </div>
      <p class="note">共 {{ urgeSummary.itemCount }} 件商品</p>
      <p v-if="pending" class="note">{{ urgeSummary.note }}</p>
    </template>

    <template v-else-if="isUrgeRefund">
      <div class="refund-head">
        <span>订单 {{ urgeRefundSummary.orderNo }}</span>
        <el-tag size="small" type="info">{{ urgeRefundSummary.statusLabel }}</el-tag>
      </div>
      <div class="refund-head">
        <span>{{ urgeRefundSummary.merchantName || '店铺' }}</span>
        <span>实付 ¥{{ urgeRefundSummary.totalAmount }}</span>
      </div>
      <p class="note">退款原因：{{ urgeRefundSummary.refundReason || '未填写' }}</p>
      <p class="note">申请时间：{{ refundAppliedText }}</p>
      <p class="note">共 {{ urgeRefundSummary.itemCount }} 件商品</p>
      <p v-if="pending" class="note">{{ urgeRefundSummary.note }}</p>
    </template>

    <template v-else-if="isRefund">
      <div class="refund-head">
        <span>订单 {{ refundSummary.orderNo }}</span>
        <el-tag size="small" type="info">{{ refundSummary.statusLabel }}</el-tag>
      </div>
      <div class="groups">
        <div
          v-for="(item, index) in refundSummary.items"
          :key="index"
          class="line"
        >
          <span class="line-name">
            {{ item.productName }}
            <small v-if="item.specText">（{{ item.specText }}）</small>
          </span>
          <span class="line-qty">×{{ item.quantity }}</span>
          <span class="line-price">¥{{ item.subtotal || item.unitPrice }}</span>
        </div>
      </div>
      <div class="total-row">
        <span>退款金额</span>
        <strong class="total">¥{{ refundSummary.totalAmount }}</strong>
      </div>
      <p class="note">退款原因：{{ refundSummary.refundReason || '未填写' }}</p>
      <p v-if="pending" class="note">{{ refundSummary.note }}</p>
    </template>

    <div v-if="action.status === 'SUCCEEDED'" class="result">
      <template v-if="isOrder && orderResult">
        <p v-for="order in orderResult.orders" :key="order.id" class="result-line">
          <span>订单 {{ order.orderNo }} · {{ order.statusLabel }} · ¥{{ order.totalAmount }}</span>
          <router-link
            v-if="order.status === 'PENDING_PAYMENT'"
            :to="`/order/${order.id}`"
            class="pay-link"
          >
            去支付
          </router-link>
        </p>
        <p v-if="hasPendingPayment" class="note">{{ orderResult.note }}</p>
      </template>
      <template v-else-if="isUrge && urgeResult">
        <p class="result-line">
          {{ urgeResult.note }}（当前状态：{{ urgeResult.statusLabel }}）
        </p>
      </template>
      <template v-else-if="isUrgeRefund && urgeRefundResult">
        <p class="result-line">
          {{ urgeRefundResult.note }}（当前状态：{{ urgeRefundResult.statusLabel }}）
        </p>
      </template>
      <template v-else-if="isRefund && refundResult">
        <p class="result-line">
          <template v-if="refundResult.status === 'REFUNDING'">
            {{ refundResult.note }}（当前状态：{{ refundResult.statusLabel }}）
          </template>
          <template v-else>
            当前状态：{{ refundResult.statusLabel }}
          </template>
        </p>
      </template>
    </div>

    <div v-if="canReprepare" class="actions">
      <el-button type="primary" size="small" :loading="busy" @click="reprepare">
        重新下单
      </el-button>
    </div>
    <p v-if="action.status === 'CANCELLED'" class="cancelled-tip">
      已取消：这张{{ isOrder ? '下单草稿' : '待确认操作' }}已作废，不会执行；需要的话请重新告诉买小购。
    </p>
    <p v-else-if="action.status === 'EXPIRED'" class="cancelled-tip">
      已过期：需要的话请重新告诉买小购准备。
    </p>
    <p v-if="action.status === 'FAILED' && action.errorMessage" class="error">
      {{ action.errorMessage }}
    </p>

    <div v-if="pending" class="actions">
      <template v-if="isOrder && editing">
        <el-button type="primary" size="small" :loading="saving" @click="saveEdit">
          保存修改
        </el-button>
        <el-button size="small" :disabled="saving" @click="cancelEdit">取消修改</el-button>
      </template>
      <template v-else>
        <el-button v-if="isOrder && canEdit" size="small" @click="startEdit">修改</el-button>
        <el-button
          type="primary"
          size="small"
          :loading="busy"
          :disabled="!canAct"
          @click="confirm"
        >
          {{ isOrder ? '确认下单' : isUrge ? '确认催发货' : isUrgeRefund ? '确认催退款' : '确认提交退款申请' }}
        </el-button>
        <el-button size="small" :disabled="!canAct" @click="cancel">取消</el-button>
      </template>
    </div>
    <p v-if="pending && isOrder" class="note edit-tip">
      可改收货地址、规格和数量；保存后按新规格重新计价。
    </p>
  </section>
</template>

<style scoped>
.action-card {
  margin-bottom: 12px;
  padding: 14px;
  background: #fff;
  border: 1px solid var(--c-border);
  border-radius: var(--radius-lg);
  box-shadow: 0 2px 10px rgba(214, 51, 108, 0.06);
}

.action-card.done {
  background: #fcfcfd;
}

.action-head {
  display: flex;
  align-items: center;
  gap: 10px;
}

.action-icon {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  flex: none;
  font-size: 16px;
  color: #fff;
  background: linear-gradient(135deg, var(--c-pink), var(--c-pink-hover));
  border-radius: var(--radius-sm);
}

.action-title {
  flex: 1;
  min-width: 0;
}

.action-name {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--c-text);
}

.action-hint {
  margin: 2px 0 0;
  font-size: 11px;
  color: var(--c-text-3);
}

.address {
  margin-top: 12px;
  padding: 9px 11px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--c-text-2);
  background: var(--c-pink-tint);
  border-radius: var(--radius-sm);
}

.address-line {
  display: flex;
  gap: 10px;
  color: var(--c-text);
}

.address p {
  margin: 2px 0 0;
}

.groups {
  margin-top: 10px;
}

.group {
  padding-top: 8px;
  border-top: 1px dashed var(--c-border);
}

.group + .group {
  margin-top: 8px;
}

.merchant {
  margin: 0 0 4px;
  font-size: 12px;
  font-weight: 600;
  color: var(--c-text-2);
}

.line {
  display: grid;
  grid-template-columns: 1fr auto auto;
  gap: 10px;
  align-items: baseline;
  padding: 3px 0;
  font-size: 13px;
  color: var(--c-text);
}

.line-name {
  min-width: 0;
  overflow-wrap: anywhere;
}

.line-name small {
  color: var(--c-text-3);
}

.sku-select {
  display: block;
  width: 100%;
  margin-top: 4px;
}

.line-qty,
.line-price {
  flex: none;
  color: var(--c-text-2);
}

.group-total {
  margin-top: 2px;
  font-size: 11px;
  color: var(--c-text-3);
  text-align: right;
}

.total-row {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-top: 10px;
  padding-top: 8px;
  font-size: 13px;
  color: var(--c-text-2);
  border-top: 1px solid var(--c-border);
}

.total {
  font-size: 16px;
  color: var(--c-pink);
}

.note {
  margin: 8px 0 0;
  font-size: 11px;
  line-height: 1.5;
  color: var(--c-text-3);
}

.refund-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 12px;
  font-size: 13px;
  color: var(--c-text);
}

.result {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--c-border);
}

.result-line {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin: 0 0 6px;
  font-size: 13px;
  color: var(--c-text);
}

.pay-link {
  color: var(--c-pink);
  font-weight: 600;
  text-decoration: none;
}

.cancelled-tip {
  margin: 8px 0 0;
  padding: 6px 8px;
  font-size: 12px;
  line-height: 1.5;
  color: #8a6d3b;
  background: #fdf7e3;
  border-radius: var(--radius-xs);
}

.error {
  margin: 8px 0 0;
  font-size: 12px;
  color: var(--c-danger);
}

.actions {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}
</style>
