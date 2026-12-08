/**
 * 与后端 DTO 一一对应的类型。
 *
 * 手写而非从 OpenAPI 生成 —— 后端接口就十来个，手写更直接。
 * 后端改了字段记得同步这里（这是手写类型唯一的成本）。
 */

/** 后端统一响应体：`{ code, message, data }` */
export interface Result<T> {
  code: number
  message: string
  data: T
}

export interface PageResponse<T> {
  records: T[]
  total: number
  page: number
  size: number
}

export interface AdminInvitationView {
  id: number
  targetUserId: number
  targetUsername: string
  targetNickname: string
  invitedBy: number
  inviterUsername: string
  approvedBy: number | null
  approverUsername: string
  status: string
  expiresAt: string
  approvedAt: string | null
  acceptedAt: string | null
  createdAt: string
  /** 只在创建成功的响应里出现一次 */
  token?: string
}

/** 品牌专区：品牌名 + 在售商品数 + 后端生成的可访问 Logo URL */
export interface BrandView {
  name: string
  count: number
  /** 空串表示没有配置 Logo，前端回落首字色块 */
  logoUrl: string
}

/** 发码响应（演示模式：直接带回验证码） */
export interface SmsCodeResult {
  code: string
  expiresInSeconds: number
}

/** 登录 / 注册成功后返回：JWT + 身份信息 */
export interface AuthResult {
  token: string
  userId: number
  username: string
  nickname: string
  /** 头像 URL，空串表示没设置 */
  avatar: string
  /** CUSTOMER / MERCHANT / ADMIN */
  role: string
  /** 商家账号才有 */
  merchantId?: number | null
  merchantName?: string
  /** PENDING / ACTIVE / REJECTED / DISABLED */
  merchantStatus?: string
}

/** 用户中心里的个人资料（不含密码与账号状态） */
export interface UserProfile {
  id: number
  username: string
  nickname: string
  phone: string
  avatar: string
  role: string
  merchantId?: number | null
  merchantName?: string
  merchantStatus?: string
}

export interface Product {
  id: number
  /** 所属商户；商品详情/店铺页用 */
  merchantId: number
  categoryId: number
  name: string
  /** 品牌专区按它筛选；空串表示未归类 */
  brand: string
  subtitle: string
  mainImage: string
  /** 列表用缩略图；空串回落到 mainImage */
  thumbImage: string
  /** 后端是 DECIMAL / BigDecimal，序列化成 JSON 数字。
   *  本项目金额量级远小于 2^53，用 number 安全；真做金融系统应该让它序列化成字符串。 */
  price: number
  /** 多规格商品这里是各 SKU 的**汇总**，具体某一款的余量看 `skus` */
  stock: number
  sales: number
  /** 1 有多规格 / 0 单规格 —— 列表页据此显示「¥19.8 起」 */
  hasSpecs: number
  detail: string | null
  /** 1 上架 / 0 下架 */
  status: number
  createdAt: string
  updatedAt: string
  /** 规格定义。**只有详情接口会返回**（列表页里是 undefined） */
  specs?: ProductSpec[]
  /** SKU 列表（库存已是实时值）。同上，只有详情会返回 */
  skus?: ProductSku[]
}

export interface ProductSpecValue {
  id: number
  specId: number
  value: string
  sort: number
}

export interface ProductSpec {
  id: number
  productId: number
  name: string
  sort: number
  values: ProductSpecValue[]
}

export interface ProductSku {
  id: number
  productId: number
  /**
   * 升序逗号分隔的规格值 id，如 `"11,12"`。
   * 它是组合的规范键 —— 前端也靠它匹配「当前选中的组合对应哪一条 SKU」。
   * 无规格商品是空串。
   */
  specValueIds: string
  /** 规格描述，如「颜色:黑色;版本:静音版」 */
  specText: string
  price: number
  stock: number
  sales: number
  image: string
  /** 规格图缩略图；空串回落到 image */
  thumbImage: string
  status: number
}

export interface SkuStockView {
  skuId: number
  stock: number
  available: boolean
}

export interface CategoryNode {
  id: number
  parentId: number
  name: string
  sort: number
  status: number
  children: CategoryNode[]
}

/** 实时库存：数据来自 Redis 库存计数器，不走商品详情缓存 */
export interface StockView {
  productId: number
  stock: number
  /** 库存 > 0 */
  available: boolean
  /** 每个 SKU 的实时余量 —— 前端选规格时用它，不必为了一个数字重拉详情 */
  skus: SkuStockView[]
}

/**
 * 购物车行：行本身的数据 + 商品**当前**信息
 * （价格/库存/上架状态都可能变，下单时才固化成订单快照）。
 */
export interface CartItemView {
  id: number
  productId: number
  /** 具体买哪个规格 */
  skuId: number
  productName: string
  productImage: string
  /** 规格描述，如「颜色:黑色」；无规格商品是空串 */
  specText: string
  price: number
  stock: number
  quantity: number
  subtotal: number
  selected: boolean
  onSale: boolean
  /** 商品和规格都在售、店铺营业中，且库存够本次数量 */
  available: boolean
  /** 所属商户；商品已删除时为 null */
  merchantId: number | null
  merchantName: string
  merchantActive: boolean
}

export interface CartView {
  items: CartItemView[]
  /** 只算「已勾选 且 可购买」的项 */
  selectedTotal: number
}

/** 顶栏角标：所有行的数量之和（30s 轮询，走 Redis 缓存，最多旧 5 分钟） */
export interface CartCountView {
  count: number
}

/**
 * 顶栏角标聚合：登录后 30s 轮询一次拿全部计数。
 * 各域自己的接口（购物车 / 聊天 / 领券中心）仍保留给明细页。
 */
export interface BadgeView {
  cartCount: number
  chat: ChatUnreadView
  claimableCoupons: number
}

export interface LotteryPrizePublicView {
  id: number
  name: string
  /** 奖品实物图 URL；空串表示无图（前端用优惠券图标兜底） */
  image: string
  level: number
  remainingStock: number
}

export interface LotteryDrawResponse {
  result: 'WIN' | 'THANKS'
  prizeId: number | null
  prizeName: string | null
  /** COUPON 已自动发券 / PHYSICAL 需填收货地址；谢谢参与为 null */
  prizeType: 'COUPON' | 'PHYSICAL' | null
  prizeCode: string | null
  message: string
}

export interface LotteryMyRecordView {
  drawn: boolean
  result: 'WIN' | 'THANKS' | null
  prizeId: number | null
  prizeName: string | null
  prizeType: 'COUPON' | 'PHYSICAL' | null
  prizeCode: string | null
  drawnAt: string | null
  /** 额外抽奖次数（签到宝箱发放）；大于 0 时今天还能继续抽 */
  extraChances: number
}

/** 活动中心 / 管理端活动；type 目前只有 LOTTERY */
export interface ActivityView {
  id: number
  type: string
  typeLabel: string
  name: string
  description: string
  primaryColor: string
  coverImage: string
  status: number
  statusLabel: string
  startAt: string
  /** 结束时间；null 表示无限期 */
  endAt: string | null
  createdAt?: string
}

export interface ActivityPayload {
  type: string
  name: string
  description: string
  primaryColor: string
  coverImage: string
  startAt: string
  /** 结束时间；null 表示无限期 */
  endAt: string | null
}

export type ActivityUpdatePayload = Omit<ActivityPayload, 'type'>

/** 管理端奖项视图（比顾客端多 weight / stock / activityId） */
export interface LotteryPrizeView {
  id: number
  activityId: number
  name: string
  image: string
  prizeType: 'COUPON' | 'PHYSICAL'
  couponId: number | null
  level: number
  weight: number
  stock: number
  remainingStock: number | null
  createdAt: string
}

export interface LotteryPrizePayload {
  name: string
  image: string
  prizeType: 'COUPON' | 'PHYSICAL'
  couponId: number | null
  level: number
  weight: number
  stock: number
}

/** 实物奖品领取单 */
export interface LotteryClaimView {
  id: number
  status: 'PENDING_ADDRESS' | 'PENDING_SHIPMENT' | 'SHIPPED'
  statusLabel: string
  receiverName: string
  receiverPhone: string
  receiverAddress: string
  trackingNo: string
  shippedAt: string | null
}

/** 我的奖品：一次中奖一条 */
export interface LotteryPrizeRecordView {
  id: number
  activityId: number
  activityName: string
  prizeId: number | null
  prizeName: string
  prizeImage: string
  prizeType: 'COUPON' | 'PHYSICAL' | null
  prizeCode: string | null
  drawnAt: string
  claim: LotteryClaimView | null
  userCouponId: number | null
  couponStatus: string | null
  couponValidTo: string | null
}

export interface LotteryClaimAddressPayload {
  receiverName: string
  receiverPhone: string
  receiverAddress: string
}

/** 管理端中奖记录 */
export interface LotteryRecordAdminView {
  id: number
  activityId: number
  userId: number
  username: string
  prizeId: number | null
  prizeName: string
  prizeType: 'COUPON' | 'PHYSICAL' | null
  prizeCode: string | null
  drawnAt: string
  claim: LotteryClaimView | null
}

export interface Address {
  id: number
  userId: number
  receiver: string
  phone: string
  province: string
  city: string
  district: string
  detail: string
  /** 1 默认 / 0 普通 */
  isDefault: number
  createdAt: string
  updatedAt: string
}

export interface AddressPayload {
  receiver: string
  phone: string
  province: string
  city: string
  district: string
  detail: string
  isDefault: boolean
}

/** 订单明细 —— **下单时的快照**，商品之后改价改名都不影响它 */
export interface OrderItem {
  id: number
  orderId: number
  productId: number
  /** 买的是哪个规格，仅供追溯 */
  skuId: number
  productName: string
  productImage: string
  /** 规格快照，如「颜色:黑色;版本:静音版」；单规格时代的旧订单是空串 */
  specText: string
  unitPrice: number
  quantity: number
  subtotal: number
  /** 当前订单项是否已评价；后端只在已完成订单里返回 */
  reviewed?: boolean
  createdAt?: string
}

export interface Order {
  id: number
  orderNo: string
  userId: number
  /** 所属商户：按店拆单后一个订单只属于一家店 */
  merchantId: number
  merchantName: string
  /** 实付金额 = originalAmount - discountAmount */
  totalAmount: number
  /** 优惠前商品总额 */
  originalAmount: number
  /** 优惠金额；未用券为 0 */
  discountAmount: number
  userCouponId: number | null
  /** 券名称快照；未用券为空串 */
  couponName: string
  /** 见后端 OrderStatus 枚举名：PENDING_PAYMENT / PAID / SHIPPED / ... */
  status: string
  /** 状态中文名；管理端/商家端列表由后端返回 */
  statusLabel?: string
  /** 以下三项是下单时的收货信息快照 */
  receiver: string
  phone: string
  address: string
  trackingNo: string
  statusBeforeRefund: string | null
  /** 下单异步补账失败原因（M31，仅 CREATE_FAILED 有值） */
  createError?: string
  refundReason: string
  refundAppliedAt: string | null
  refundHandledAt: string | null
  paidAt: string | null
  shippedAt: string | null
  completedAt: string | null
  cancelledAt: string | null
  createdAt: string
  updatedAt: string
}

export interface OrderView {
  order: Order
  /** 状态中文名，由后端给 */
  statusLabel: string
  items: OrderItem[]
  itemCount: number
  /**
   * 列表附带的售后单摘要（详情接口为 null）。
   * 订单状态只有单值，售后状态单独放在这里辅助展示。
   */
  afterSale: { status: string; statusLabel: string } | null
}

// ── 虚拟物流 ──

export interface LogisticsTimelineItem {
  status: string
  label: string
  time: string
  done: boolean
}

export interface LogisticsView {
  orderNo: string
  trackingNo: string
  carrier: string
  courierName: string
  courierPhone: string
  status: string
  statusLabel: string
  shippedAt: string
  eta: string
  deliveredAt: string
  /** 0–100 的运输进度，用来在地图上插值快递员位置 */
  progress: number
  originName: string
  originLng: number
  originLat: number
  destAddress: string
  timeline: LogisticsTimelineItem[]
}

/** 一次结算生成多个子订单（按商户拆单） */
export interface CheckoutView {
  orders: OrderView[]
  /** 第一个子订单，向后兼容旧响应结构 */
  order: Order
  statusLabel: string
  items: OrderItem[]
  itemCount: number
}

// ── 管理端请求 / 回显 ──────────────────────────────────────────────

/** 管理端：某个商品的规格与 SKU 回显 */
export interface ProductSkuView {
  specs: ProductSpec[]
  skus: ProductSku[]
}

/** 管理端：分类新增/编辑。parentId 传 0 表示顶层 */
export interface CategoryPayload {
  parentId: number | null
  name: string
  sort: number
  enabled: boolean
}

/** 管理端：商品新增/编辑 */
export interface ProductPayload {
  categoryId: number
  name: string
  subtitle: string
  mainImage: string
  price: number
  stock: number
  detail: string
  onSale: boolean
}

/** 管理端：规格值。已有值传真实正数 id，新建值传负数临时 id */
export interface SpecValuePayload {
  id: number
  value: string
}

/** 管理端：规格。已有规格传真实 id，新建传 null */
export interface SpecPayload {
  id: number | null
  name: string
  values: SpecValuePayload[]
}

/** 管理端：单个 SKU 组合 */
export interface SkuPayload {
  /** 每组规格各选一个值；无规格商品传空数组 */
  specValueIds: number[]
  price: number
  /** 仅新建 SKU 生效；已有 SKU 的库存由后端保留 */
  stock: number
  image: string
}

/** 管理端：规格与 SKU 整组覆盖保存 */
export interface SkuSavePayload {
  specs: SpecPayload[]
  skus: SkuPayload[]
}

/** 管理端：调整已有 SKU 的库存（expectedStock 用于条件更新） */
export interface AdjustSkuStockPayload {
  stock: number
  expectedStock: number
}

/** 管理端：发货 */
export interface ShipPayload {
  trackingNo: string
}

// ── 用户中心后续功能 ──────────────────────────────────────────────

/** 收藏列表项 */
export interface FavoriteView {
  id: number
  productId: number
  name: string
  subtitle: string
  mainImage: string
  price: number
  /** 1 上架 / 0 下架；商品已删除时也为 0 */
  status: number
  createdAt: string
  merchantId: number | null
  merchantName: string
}

/** 足迹列表项 */
export interface FootprintView {
  id: number
  productId: number
  name: string
  subtitle: string
  mainImage: string
  price: number
  status: number
  viewedAt: string
  merchantId: number | null
  merchantName: string
}

/** 商品详情页公开评价 */
export interface ReviewView {
  id: number
  rating: number
  content: string
  userNickname: string
  userAvatar: string
  createdAt: string
}

export interface ReviewSummary {
  averageRating: number
  count: number
  /** 5→1 星的可见评价数；JSON 对象的 key 是字符串 */
  distribution: Record<string, number>
}

/** 我的评价 */
export interface MyReviewView {
  id: number
  orderItemId: number
  productId: number
  productName: string
  productImage: string
  merchantId: number
  merchantName: string
  rating: number
  content: string
  /** 1 展示 / 0 已被管理端隐藏 */
  status: number
  createdAt: string
}

/** 商品提问（问大家） */
export interface ProductQuestionView {
  id: number
  content: string
  userNickname: string
  userAvatar: string
  answerCount: number
  createdAt: string
  /** 最新两条回答预览 */
  answers: ProductAnswerView[]
}

export interface ProductAnswerView {
  id: number
  content: string
  userNickname: string
  userAvatar: string
  createdAt: string
}

/** 提交评价 */
export interface ReviewPayload {
  orderItemId: number
  rating: number
  content: string
}

/** 管理端评价列表项 */
export interface AdminReviewView {
  id: number
  userId: number
  userNickname: string
  merchantId: number
  merchantName: string
  productId: number
  productName: string
  rating: number
  content: string
  status: number
  createdAt: string
}

/** 优惠券模板（管理端） */
export interface Coupon {
  id: number
  /** NULL=平台券；非空=店铺券 */
  merchantId: number | null
  name: string
  /** AMOUNT 满减 / RATE 折扣 */
  discountType: 'AMOUNT' | 'RATE'
  thresholdAmount: number
  discountAmount: number
  /** 折扣率；仅 RATE 有效，如 0.70 表示 7 折 */
  discountRate: number | null
  totalCount: number
  claimedCount: number
  validFrom: string
  validTo: string
  /** 1 可领 / 0 停用 */
  status: number
  createdAt: string
  updatedAt: string
}

/** 领券中心列表项 */
export interface CouponView {
  id: number
  merchantId: number | null
  merchantName: string
  name: string
  /** AMOUNT 满减 / RATE 折扣 */
  discountType: 'AMOUNT' | 'RATE'
  thresholdAmount: number
  discountAmount: number
  discountRate: number | null
  totalCount: number
  claimedCount: number
  remainingCount: number
  validFrom: string
  validTo: string
  claimed: boolean
}

/** 我的券 */
export interface UserCouponView {
  id: number
  couponId: number
  merchantId: number | null
  merchantName: string
  couponName: string
  /** AMOUNT 满减 / RATE 折扣 */
  discountType: 'AMOUNT' | 'RATE'
  thresholdAmount: number
  discountAmount: number
  discountRate: number | null
  validFrom: string
  validTo: string
  /** UNUSED / USED / EXPIRED（EXPIRED 可能由后端按数据库时间计算） */
  status: string
  usedOrderId: number | null
  createdAt: string
}

/** 管理端新建/编辑优惠券模板 */
export interface CouponPayload {
  name: string
  /** AMOUNT 满减 / RATE 折扣；不传按满减处理 */
  discountType?: 'AMOUNT' | 'RATE'
  thresholdAmount: number
  discountAmount: number
  /** 折扣率；仅 RATE 有效，如 0.70 表示 7 折 */
  discountRate?: number | null
  totalCount: number
  validFrom: string
  validTo: string
  enabled: boolean
  /** NULL/undefined=平台券；非空=指定店铺券 */
  merchantId?: number | null
}

// ── 多商户 ──────────────────────────────────────────────────────

/** 店铺信息：公开店铺页 / 商家资料 / 入驻申请状态共用 */
export interface MerchantView {
  id: number
  name: string
  logo: string
  description: string
  contactName: string
  contactPhone: string
  /** 发货地址；shipLng/shipLat 都为空时物流回退虚拟转运中心 */
  shipProvince: string
  shipCity: string
  shipDistrict: string
  shipAddress: string
  shipLng: number | null
  shipLat: number | null
  /** PENDING / ACTIVE / REJECTED / DISABLED */
  status: string
  rejectReason: string
  ownerUserId: number | null
  createdAt: string
}

/** 平台后台商户列表项 */
export interface AdminMerchantView extends MerchantView {
  ownerUsername: string
  /** 近 30 天成交额 */
  gmv30: string
  /** 近 30 天订单数 */
  orders30: number
  /** 近 30 天退款中 / 已退款订单数 */
  refunding30: number
  /** 在售商品数 */
  onSaleProducts: number
  /** 低库存 SKU 数（stock <= 10） */
  lowStockSkus: number
}

/** 商户经营详情 */
export interface AdminMerchantOperationsView {
  merchant: AdminMerchantView
  gmv30: string
  orders30: number
  refunding30: number
  onSaleProducts: number
  lowStockSkus: number
  trend: AdminDashboardTrendPoint[]
  topProducts: Array<{
    productId: number
    name: string
    image: string
    price: string
    stock: number
    sales: number
  }>
  recentOrders: Array<{
    id: number
    orderNo: string
    totalAmount: string
    status: string
    statusLabel: string
    createdAt: string
  }>
}

/** 商家后台经营看板 */
export interface MerchantDashboardView {
  merchantName: string
  todayGmv: string
  todayOrders: number
  gmv30: string
  paidOrders30: number
  orders30: number
  refunding30: number
  avgOrderValue30: string
  pendingShipment: number
  pendingRefund: number
  onSaleProducts: number
  lowStockSkus: number
  trend: AdminDashboardTrendPoint[]
  topProducts: Array<{
    productId: number
    name: string
    image: string
    price: string
    stock: number
    sales: number
  }>
  lowStockList: Array<{
    productId: number
    productName: string
    image: string
    skuId: number
    specText: string
    stock: number
  }>
  recentOrders: Array<{
    id: number
    orderNo: string
    totalAmount: string
    status: string
    statusLabel: string
    createdAt: string
  }>
}

/** 平台后台用户列表项（不含密码） */
export interface AdminUserView {
  id: number
  username: string
  nickname: string
  phone: string
  avatar: string
  /** 1 正常 / 0 禁用 */
  status: number
  role: string
  merchantId: number | null
  createdAt: string
  updatedAt: string
}

/** 平台后台操作审计 */
export interface AdminAuditView {
  id: number
  actorUserId: number
  actorUsername: string
  action: string
  targetType: string
  targetId: number | null
  summary: string
  result: string
  errorMessage: string
  ip: string
  userAgent: string
  traceId: string
  detail: string
  createdAt: string
}

export interface AdminDashboardTrendPoint {
  date: string
  amount: string
  orders: number
}

export interface AdminDashboardPendingOrder {
  id: number
  orderNo: string
  merchantName: string
  totalAmount: string
  statusLabel: string
  createdAt: string
}

export interface AdminDashboardPendingMerchant {
  id: number
  name: string
  contactName: string
  createdAt: string
}

export interface AdminDashboardLowStock {
  productId: number
  productName: string
  image: string
  skuId: number
  specText: string
  stock: number
}

export interface AdminDashboardView {
  todayGmv: string
  todayOrders: number
  todayPaidOrders: number
  pendingShipments: number
  pendingRefunds: number
  pendingMerchants: number
  lowStockSkus: number
  totalUsers: number
  activeMerchants: number
  onSaleProducts: number
  trend: AdminDashboardTrendPoint[]
  pendingShipmentOrders: AdminDashboardPendingOrder[]
  pendingRefundOrders: AdminDashboardPendingOrder[]
  pendingMerchantList: AdminDashboardPendingMerchant[]
  lowStockList: AdminDashboardLowStock[]
}

/** 数据报表预览（管理端 / 商家端共用）；金额列由后端返回数字，不再二次格式化 */
export interface ReportView {
  type: string
  title: string
  headers: string[]
  rows: Array<Array<string | number>>
  /** 实际查询行数（最多 5000） */
  totalRows: number
  /** 是否触发了 5000 行导出上限 */
  truncated: boolean
}

export interface ReportQuery {
  dateFrom: string
  dateTo: string
  merchantId?: number
  groupBy?: 'day' | 'merchant'
}

export type ReportFormat = 'csv' | 'xlsx'

/** 入驻申请 / 店铺资料修改 */
export interface MerchantPayload {
  name: string
  logo: string
  description: string
  contactName: string
  contactPhone: string
}

/** 商家 / 平台自营的发货地址；经纬度成对为空表示未定位 */
export interface ShipAddressPayload {
  province: string
  city: string
  district: string
  address: string
  lng: number | null
  lat: number | null
}

// ── 在线聊天 ──────────────────────────────────────────────────────

export type ChatScope = 'CUSTOMER' | 'MERCHANT'
export type ChatSenderType = ChatScope | 'AGENT' | 'SYSTEM'
export type ChatContentType = 'TEXT' | 'IMAGE' | 'PRODUCT' | 'ORDER' | 'ORDER_CONFIRM'

export interface ChatProductCard {
  productId: number
  name: string
  image: string
  price: number
  merchantId: number
  status: number
}

export interface ChatOrderCard {
  orderId: number
  orderNo: string
  status: string
  statusLabel: string
  totalAmount: number
  firstItemName: string
  firstItemImage: string
}

export interface ChatMessage {
  id: number
  conversationId: number
  senderUserId: number
  senderType: ChatSenderType
  contentType: ChatContentType
  content: string
  card: ChatProductCard | ChatOrderCard | null
  createdAt: string
}

export interface ConversationView {
  id: number
  merchantId: number
  merchantName: string
  merchantLogo: string
  customerId: number
  customerName: string
  customerAvatar: string
  lastMessageId: number | null
  lastMessagePreview: string
  lastMessageAt: string | null
  /** 当前身份在这条会话里的未读数 */
  unread: number
  peerOnline: boolean
  createdAt: string
}

export interface ChatMessagePage {
  records: ChatMessage[]
  hasMore: boolean
  peerLastReadMessageId: number | null
}

export interface ChatUnreadView {
  customerUnread: number
  merchantUnread: number
}

export interface ChatStreamTicket {
  ticket: string
  expiresInSeconds: number
}

export interface ChatSendPayload {
  type: ChatContentType
  text?: string
  imageUrl?: string
  productId?: number
  orderId?: number
}

export interface StartConversationPayload {
  merchantId: number
  productId?: number
  orderId?: number
}

// ── 买小购客服智能体 ─────────────────────────────────────────────

export interface AgentImage {
  url: string
  caption: string
}

/** 导购推荐的商品卡（M11/M12） */
export interface AgentProductCard {
  productId: string
  name: string
  image: string
  price: string
  stock: string
  sales: string
  rating: string
  merchantName: string
  specText: string
  categoryName: string
}

export interface AgentFormOption {
  value: string
  label: string
}

/** 会话内表单字段；type 取 text / number / select / date */
export interface AgentFormField {
  name: string
  label: string
  type: string
  required: boolean
  placeholder: string
  defaultValue: string
  /** type=select 时有值 */
  options: AgentFormOption[]
}

/** 会话内表单（协议见 rag_helper/proto/agent.proto）；meta 是 agent 上下文，前端不渲染 */
export interface AgentFormRequest {
  formId: string
  formType: string
  title: string
  description: string
  fields: AgentFormField[]
  submitLabel: string
  expiresInSeconds: number
  meta: Record<string, string>
}

/** 表单回传：作为下一轮 Converse 的 formResult */
export interface AgentFormResult {
  formId: string
  values: Record<string, string>
}

export interface AgentHistoryMessage {
  role: string
  text: string
  images: AgentImage[]
  products: AgentProductCard[]
  /** 历史里的表单只读展示，不可再提交 */
  forms: AgentFormRequest[]
  ts: string
  traces: AgentTraceEvent[]
}

export interface AgentHistoryView {
  messages: AgentHistoryMessage[]
}

export interface AgentSessionView {
  sessionId: string
  title: string
  count: number
  lastAt: string
}

export interface AgentConversePayload {
  sessionId?: string | null
  message: string
  /** 表单回传；普通文本对话不传 */
  formResult?: AgentFormResult | null
}

/** 客服设置（顾客级，服务端持久化）；没保存过时返回默认值 */
export interface AgentPreferences {
  /** 联网搜索：默认 true */
  webSearchEnabled: boolean
  /** 流式输出：默认 false；开启后 agent 才会推 delta 事件 */
  streamEnabled: boolean
}

export interface AgentStartEvent {
  sessionId: string
  runId: string
}

export interface AgentTraceEvent {
  kind: string
  agent: string
  detail: string
}

export interface AgentUsageEvent {
  calls: number
  failed: number
  totalTokens: number
  cost: number
  elapsedMs: number
  unpricedCalls: number
}

export interface AgentFinalEvent {
  answer: string
  images: AgentImage[]
  products: AgentProductCard[]
  /** 本轮下发的表单（最多 1 张）；无表单时为空数组 */
  forms: AgentFormRequest[]
  webOnly: boolean
}

export interface AgentErrorEvent {
  code: string
  message: string
  retryable: boolean
}

export type AgentStreamEvent =
  | ({ type: 'start' } & AgentStartEvent)
  | ({ type: 'trace' } & AgentTraceEvent)
  | { type: 'delta'; delta: string }
  | ({ type: 'usage' } & AgentUsageEvent)
  | ({ type: 'final' } & AgentFinalEvent)
  | ({ type: 'error' } & AgentErrorEvent)
  | { type: 'done'; reason: 'final' | 'stopped' | 'error' }

// ── 智能体待确认动作（M9 下单 / M10 退款申请）──

export type AgentActionType =
  | 'CREATE_ORDER'
  | 'APPLY_REFUND'
  | 'URGE_SHIPMENT'
  | 'URGE_REFUND'
  | 'ORDER_WATCH'
export type AgentActionStatus =
  | 'PENDING'
  | 'PENDING_CONFIRM'
  | 'EXECUTING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'CANCELLED'
  | 'EXPIRED'

export interface AgentActionItem {
  /** 下单草稿可编辑用；旧的已生成草稿可能没有 */
  productId?: number
  skuId?: number
  productName: string
  specText?: string
  quantity: number
  unitPrice: string
  subtotal?: string
  image?: string
}

export interface AgentOrderGroup {
  merchantId: number
  merchantName: string
  items: AgentActionItem[]
  subtotal: string
  discount: string
  total: string
}

export interface AgentOrderSummary {
  address: {
    id: number
    receiver: string
    phone: string
    address: string
  }
  groups: AgentOrderGroup[]
  itemCount: number
  originalAmount: string
  discountAmount: string
  totalAmount: string
  note: string
}

export interface AgentRefundSummary {
  orderNo: string
  merchantName: string
  status: string
  statusLabel: string
  totalAmount: string
  /** 会话内表单收集的退款原因；老草稿为「未填写」 */
  refundReason: string
  items: AgentActionItem[]
  note: string
}

export interface AgentOrderResult {
  orders: Array<{
    id: number
    orderNo: string
    status: string
    statusLabel: string
    totalAmount: string
  }>
  note: string
}

export interface AgentRefundResult {
  orderId: number
  orderNo: string
  status: string
  statusLabel: string
  note: string
}

export interface AgentUrgeShipmentSummary {
  orderNo: string
  merchantName: string
  status: string
  statusLabel: string
  totalAmount: string
  itemCount: number
  items: AgentActionItem[]
  note: string
}

export interface AgentUrgeShipmentResult {
  orderId: number
  orderNo: string
  merchantName: string
  status: string
  statusLabel: string
  note: string
}

export interface AgentUrgeRefundSummary {
  orderNo: string
  merchantName: string
  status: string
  statusLabel: string
  totalAmount: string
  refundReason: string
  refundAppliedAt: string
  itemCount: number
  items: AgentActionItem[]
  note: string
}

export interface AgentUrgeRefundResult {
  orderId: number
  orderNo: string
  merchantName: string
  status: string
  statusLabel: string
  refundReason: string
  refundAppliedAt: string
  note: string
}

export interface AgentActionView {
  actionNo: string
  type: AgentActionType
  status: AgentActionStatus
  summary:
    | AgentOrderSummary
    | AgentRefundSummary
    | AgentUrgeShipmentSummary
    | AgentUrgeRefundSummary
  result:
    | AgentOrderResult
    | AgentRefundResult
    | AgentUrgeShipmentResult
    | AgentUrgeRefundResult
    | null
  errorMessage: string
  expiresAt: string
  createdAt: string
}

// ── 售后（M30）──

export interface AfterSaleItem {
  id: number
  afterSaleId: number
  orderItemId: number
  productId: number
  skuId: number
  productName: string
  productImage: string
  specText: string
  unitPrice: number
  quantity: number
  refundAmount: number
  createdAt?: string
}

export interface AfterSaleTimelineItem {
  time: string
  title: string
  detail: string
}

export interface AfterSaleView {
  id: number
  afterSaleNo: string
  orderId: number
  orderNo: string
  userId: number
  merchantId: number
  merchantName: string
  type: string
  typeLabel: string
  status: string
  statusLabel: string
  reasonCode: string
  reasonLabel: string
  reasonText: string
  evidenceImages: string[]
  applyAmount: number
  refundAmount: number
  rejectReason: string
  returnTrackingNo: string
  returnCarrier: string
  reviewDeadline: string | null
  reviewedAt: string | null
  shippedBackAt: string | null
  receivedAt: string | null
  refundedAt: string | null
  cancelledAt: string | null
  createdAt: string
  items: AfterSaleItem[]
  timeline: AfterSaleTimelineItem[]
  canApprove: boolean
  canReject: boolean
  canConfirmReceived: boolean
  canCancel: boolean
  canShipBack: boolean
}

export interface AfterSaleReasonView {
  id: number
  code: string
  label: string
  sort: number
  status: number
}

export interface AfterSaleStatsView {
  counts: Record<string, number>
  total: number
}

export interface NotificationView {
  id: number
  type: string
  title: string
  content: string
  link: string
  read: boolean
  createdAt: string
}

export interface NotificationListView {
  unreadCount: number
  items: NotificationView[]
}


export interface PermissionView {
  roles: string[]
  permissions: string[]
}

// ── 签到 / 招财树宝箱 ──────────────────────────────────────────

export interface CheckinChestRewardView {
  /** COUPON 优惠券 / LOTTERY_CHANCE 抽奖机会 */
  rewardType: 'COUPON' | 'LOTTERY_CHANCE'
  /** 展示文案：券名称或「抽奖机会」 */
  label: string
  amount: number
}

export interface CheckinChestView {
  id: number
  level: number
  energyThreshold: number
  /** LOCKED 未解锁 / CLAIMABLE 可开启 / CLAIMED 已领取 */
  state: 'LOCKED' | 'CLAIMABLE' | 'CLAIMED'
  stateLabel: string
  rewards: CheckinChestRewardView[]
}

export interface CheckinOverviewView {
  /** yyyy-MM */
  month: string
  /** 本月已签到日期（1-31） */
  signedDays: number[]
  signedToday: boolean
  /** 今天签到可得（或已得）的能量 */
  todayEnergy: number
  /** 本月累计能量 */
  energy: number
  chests: CheckinChestView[]
}

/** 管理端宝箱奖励配置 */
export interface CheckinChestRewardAdminView {
  id: number
  rewardType: 'COUPON' | 'LOTTERY_CHANCE'
  couponId: number | null
  couponName: string | null
  amount: number
}

/** 管理端宝箱配置 */
export interface CheckinChestAdminView {
  id: number
  level: number
  energyThreshold: number
  enabled: boolean
  rewards: CheckinChestRewardAdminView[]
}

export interface CheckinChestRewardPayload {
  rewardType: 'COUPON' | 'LOTTERY_CHANCE'
  couponId?: number | null
  amount: number
}

export interface CheckinChestUpdatePayload {
  energyThreshold: number
  enabled: boolean
  rewards: CheckinChestRewardPayload[]
}

