# 一次买够 · 后端 API 接口文档

> 适用版本：schema v49（2026-12-15，含 V35 站内通知、V36 RBAC、V39 平台政策、V42 活动平台、V46 签到、V47 数据报表导出、V48 历史券奖品修复、V49 催办草稿清理；完整列表见 `itsmygo-app/src/main/resources/db/migration`）
> 服务地址：`http://localhost:8080`（开发环境，前端经 Vite 代理 `/api` 访问）
> 本文覆盖 `itsmygo-app/src/main/java/com/tsuk1/itsmygo/controller/` 及其功能模块子包下的全部接口。

---

## 1. 通用约定

### 1.1 请求格式

- 除文件上传外，请求与响应均为 `application/json; charset=UTF-8`。
- 时间字段为 ISO-8601 本地时间，如 `2026-10-20T19:03:01`。
- 金额字段为 `BigDecimal`，JSON 中是数字（如 `66.00`）。
- 文件上传使用 `multipart/form-data`，字段名统一为 `file`。

### 1.2 认证

登录/注册成功后返回 JWT，后续请求放在请求头：

```http
Authorization: Bearer <token>
```

角色只有三种：`CUSTOMER`、`MERCHANT`、`ADMIN`。
**权限以数据库为准**（`AuthIdentityResolver` 实时查询，60 秒缓存）；JWT 里的 role 不参与授权。
店铺不是 `ACTIVE` 时，商家角色会临时降为 `CUSTOMER`，旧 token 立即失去商家权限。

### 1.3 统一响应

```json
{
  "code": 200,
  "message": "成功",
  "data": {}
}
```

| code | 含义 | HTTP 状态 |
|---|---|---|
| 200 | 成功 | 200 |
| 400 | 参数错误 / 业务规则不满足 | **200** |
| 401 | 未登录、token 无效或已过期 | 401（Security 层）或 200（业务抛出） |
| 403 | 无权限 | 403（Security 层）或 200（业务抛出） |
| 404 | 资源不存在 / 越权访问 | **200** |
| 429 | 触发限流 | **200** |
| 500 | 服务器内部错误 | **200** |

> 注意：除了 Security 层直接返回的 401/403，其余业务错误 HTTP 状态仍是 200，
> 调用方必须判断响应体里的 `code`。

### 1.4 分页

```json
{
  "records": [],
  "total": 100,
  "page": 1,
  "size": 20
}
```

- `page` 从 1 开始。
- `size` 会被服务端夹在 1–100，防止一次拉穿数据库。
- 并不是所有列表都分页，见各接口说明。

### 1.5 枚举

**订单状态 `OrderStatus`**

| 值 | 含义 |
|---|---|
| `PENDING_PAYMENT` | 待支付 |
| `PAID` | 待发货 |
| `SHIPPED` | 待收货 |
| `COMPLETED` | 已完成 |
| `CANCELLED` | 已取消（终态） |
| `REFUNDING` | 退款中（旧整单退款） |
| `REFUNDED` | 已退款（终态） |
| `AFTER_SALE` | 售后中（有进行中售后单；售后结束后恢复申请前状态或进入已退款） |

**店铺状态 `Merchant.status`**

`PENDING` / `ACTIVE` / `REJECTED` / `DISABLED`

**用户券状态**

`UNUSED` / `USED` / `EXPIRED`

**聊天**

| 字段 | 取值 |
|---|---|
| `senderType` | `CUSTOMER` / `MERCHANT` / `AGENT`（买小购代发的平台客服消息） |
| `contentType` | `TEXT` / `IMAGE` / `PRODUCT` / `ORDER` / `ORDER_CONFIRM` |

### 1.6 权限标记

| 标记 | 含义 |
|---|---|
| 公开 | 无需登录 |
| 登录 | 任意已登录用户 |
| 顾客 | 已登录且不是 `ADMIN`（商家账号也可以作为顾客） |
| 商家 | `MERCHANT` 且店铺 `ACTIVE` |
| 管理员 | `ADMIN` |

---

## 2. 公共数据结构

### 2.1 认证与用户

**LoginResponse**

| 字段 | 类型 | 说明 |
|---|---|---|
| `token` | string | JWT |
| `userId` | number | 用户 ID |
| `username` | string | 用户名 |
| `nickname` | string | 昵称 |
| `avatar` | string | 头像 URL，空串表示未设置 |
| `role` | string | `CUSTOMER` / `MERCHANT` / `ADMIN` |
| `merchantId` | number/null | 商家账号有值 |
| `merchantName` | string | 店铺名 |
| `merchantStatus` | string | 店铺状态 |

**ProfileView**

`id, username, nickname, phone, avatar, role, merchantId, merchantName, merchantStatus`

`GET /api/auth/me` 返回的是 `CurrentUser`：`id, username, role, merchantId`。

### 2.2 地址

`Address`：`id, userId, receiver, phone, province, city, district, detail, isDefault(1/0), createdAt, updatedAt`

`AddressRequest`：

```json
{
  "receiver": "张三",
  "phone": "13800000000",
  "province": "广东省",
  "city": "深圳市",
  "district": "南山区",
  "detail": "科技园 1 号",
  "isDefault": true
}
```

### 2.3 分类

`Category`：`id, parentId, name, sort, status(1 启用/0 停用), createdAt, updatedAt`

`CategoryNode`：`id, parentId, name, sort, status, children[]`

`CategoryRequest`：`parentId`（null/0 表示顶层）、`name`、`sort`、`enabled`

### 2.4 商品与 SKU

**Product**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` | number | 商品 ID |
| `merchantId` | number | 所属店铺 |
| `categoryId` | number | 分类 |
| `name` / `subtitle` | string | 名称 / 副标题 |
| `brand` | string | 品牌（品牌专区筛选依据，空串表示未归类） |
| `mainImage` | string | 主图 URL |
| `thumbImage` | string | 列表缩略图 URL；空串回落到 `mainImage` |
| `price` | number | 汇总价（在售 SKU 最低价） |
| `stock` | number | 汇总库存（在售 SKU 库存之和） |
| `sales` | number | 销量 |
| `hasSpecs` | number | 1 多规格 / 0 单规格 |
| `detail` | string | 富文本/详情 |
| `status` | number | 1 上架 / 0 下架 |
| `specs` | array/null | 仅详情返回：`ProductSpec[]` |
| `skus` | array/null | 仅详情返回：`ProductSku[]`（库存为 Redis 实时值） |

**ProductSpec**：`id, productId, name, sort, createdAt, updatedAt, values[]`
**ProductSpecValue**：`id, specId, value, sort, createdAt, updatedAt`
**ProductSku**：`id, productId, specValueIds(升序逗号串，空串=默认 SKU), specText, price, stock, sales, image, thumbImage, status(1 在售/0 停用), createdAt, updatedAt`
**ProductSkuView**：`{ specs: ProductSpec[], skus: ProductSku[] }`（SKU 库存为 Redis 实时值）
**BrandView**：`{ name: string, count: number }` —— 品牌名 + 当前在售商品数

**ProductRequest**（管理端/商家端共用）：

```json
{
  "categoryId": 1,
  "name": "商品名",
  "subtitle": "副标题",
  "mainImage": "https://...",
  "price": 66.00,
  "stock": 10,
  "detail": "详情",
  "onSale": true
}
```

**SkuSaveRequest**（整组覆盖）：

```json
{
  "specs": [
    { "id": null, "name": "颜色", "values": [{ "id": -1, "value": "黑色" }] }
  ],
  "skus": [
    { "specValueIds": [-1], "price": 66.00, "stock": 10, "image": "" }
  ]
}
```

- 已有规格/值传真实 id；新建规格传 `null`，新建规格值传**负数临时 id**。
- 已存在 SKU 的 `stock` 会被忽略；库存调整走单独接口。
- 无规格商品：`specs: []`、`skus: [{ "specValueIds": [], ... }]`。

**AdjustSkuStockRequest**：`{ "stock": 20, "expectedStock": 10 }`（CAS，原库存不一致则拒绝）

**StockView**：

```json
{
  "productId": 1,
  "stock": 10,
  "available": true,
  "skus": [{ "skuId": 2, "stock": 5, "available": true }]
}
```

### 2.5 购物车

**CartView**：`{ items: CartItemView[], selectedTotal: number }`

**CartItemView**：

`id, productId, skuId, productName, productImage, specText, price, stock, quantity, subtotal, selected, onSale, available, merchantId, merchantName, merchantActive`

- `selectedTotal` 只计算「已勾选且可购买」的行。
- `available=false` 表示商品/规格下架、店铺停用或库存不足。

**CartCountView**：`{ count: number }` —— 所有购物车行 `quantity` 之和，供顶栏角标使用。
它有 Redis 缓存（TTL 5 分钟），**可能最多旧 5 分钟**；需要实时明细请用 `GET /api/cart`。

### 2.6 订单

**Order**

| 字段 | 类型 | 说明 |
|---|---|---|
| `id` / `orderNo` | number/string | 订单 ID / 订单号（19 位数字字符串，雪花 ID，D64） |
| `userId` / `merchantId` | number | 买家 / 店铺 |
| `merchantName` | string | 店铺名快照（部分接口回填） |
| `totalAmount` | number | 实付 |
| `originalAmount` | number | 优惠前商品总额 |
| `discountAmount` | number | 优惠金额 |
| `refundedAmount` | number | 累计已退金额（售后单累加）；等于 `totalAmount` 表示整单退完 |
| `userCouponId` / `couponName` | number/string | 使用的券及名称快照 |
| `status` | string | 见订单状态枚举；M31 起下单可能先返回 `CREATING`（创建中） |
| `createError` | string | 下单异步补账失败原因（仅 `CREATE_FAILED` 有值，M31） |
| `receiver` / `phone` / `address` | string | 收货信息快照 |
| `trackingNo` | string | 物流单号 |
| `statusBeforeRefund` | string/null | 申请退款 / 售后前的状态（`REFUNDING` / `AFTER_SALE` 期间有值） |
| `refundReason` | string | 退款原因（≤200 字，未申请过为空串） |
| `refundAppliedAt` | datetime/null | 退款申请时间 |
| `refundHandledAt` | datetime/null | 退款处理（同意 / 驳回）时间 |
| `paidAt/shippedAt/completedAt/cancelledAt/createdAt/updatedAt` | datetime | 时间 |

**OrderItem**：`id, orderId, productId, skuId, productName, productImage, specText, unitPrice, quantity, subtotal, createdAt, reviewed(可选)`

**OrderView**：`{ order: Order, statusLabel: string, items: OrderItem[], itemCount: number, afterSale: {status, statusLabel} | null }`

- `afterSale`（2026-12-06）：列表接口附带的**有效售后单摘要**（进行中优先、同优先级取最新；
  驳回 / 撤销不算），`null` 表示没有。**订单状态仍是单值**，售后状态只作为列表辅助信息；
  详情接口固定为 `null`（详情页有独立的「售后记录」区块）。

**CheckoutView**：

```json
{
  "orders": [OrderView],
  "order": Order,
  "statusLabel": "待支付",
  "items": [OrderItem],
  "itemCount": 2
}
```

- `orders` 是本次按店拆出的全部子订单。
- 顶层 `order/statusLabel/items/itemCount` 镜像第一个子订单，兼容旧调用方。

**CreateOrderRequest**：

```json
{
  "addressId": 1,
  "token": "一次性提交令牌",
  "items": [
    { "productId": 1, "skuId": 2, "quantity": 1 }
  ],
  "coupons": [
    { "merchantId": 1, "userCouponId": 10 }
  ]
}
```

- `items` 为空表示从购物车勾选行结算；非空表示「立即购买」，不碰购物车。
- `coupons`：每个店铺最多一张；同一张券不能出现在多个店铺；平台券可分配给任意一个子订单。

### 2.7 评价

**ReviewRequest**：`{ "orderItemId": 1, "rating": 5, "content": "很好" }`

- 仅已完成订单项可评；同一订单项只能评一次；`rating` 1–5。

**ReviewView**（公开评价）：`id, rating, content, userNickname, userAvatar, createdAt`
**ReviewSummary**：`{ averageRating: number, count: number }`
**MyReviewView**：`id, orderItemId, productId, productName, productImage, merchantId, merchantName, rating, content, status(1 展示/0 隐藏), createdAt`
**AdminReviewView**：`id, userId, userNickname, merchantId, merchantName, productId, productName, rating, content, status, createdAt`
**ReviewVisibleRequest**：`{ "visible": false }`

### 2.8 优惠券

**Coupon**（模板，管理/商家接口返回）：

`id, merchantId(NULL=平台券), name, discountType(AMOUNT 满减 / RATE 折扣), thresholdAmount, discountAmount, discountRate, totalCount, claimedCount, validFrom, validTo, status(1 启用/0 停用), createdAt, updatedAt`

**CouponView**（领券中心）：

`id, merchantId, merchantName, name, discountType, thresholdAmount, discountAmount, discountRate, totalCount, claimedCount, remainingCount, validFrom, validTo, claimed`

**UserCouponView**（我的券）：

`id, couponId, merchantId, merchantName, couponName, discountType, thresholdAmount, discountAmount, discountRate, validFrom, validTo, status, usedOrderId, createdAt`

**CouponRequest**：

```json
{
  "name": "满100减20",
  "discountType": "AMOUNT",
  "thresholdAmount": 100.00,
  "discountAmount": 20.00,
  "discountRate": null,
  "totalCount": 100,
  "validFrom": "2026-10-01T00:00:00",
  "validTo": "2026-12-31T23:59:59",
  "enabled": true,
  "merchantId": null
}
```

- `merchantId=null` 建平台券；非空建店铺券（仅管理员可指定店铺）。
- 券一旦有领取记录，归属/类型/金额/有效期不可修改。
- `discountType` 不传按 `AMOUNT` 处理；`RATE` 时 `discountRate` 取 0–1（0.70 = 7 折），
  `discountAmount` 传 0 / 不传；`AMOUNT` 时 `discountRate` 必须为空。
- `visible=0` 的内部券不在领券中心展示，也不能直接领取（签到宝箱等渠道专用）。

### 2.9 商户与店铺

**MerchantView**：`id, name, logo, description, contactName, contactPhone, shipProvince, shipCity, shipDistrict, shipAddress, shipLng, shipLat, status, rejectReason, ownerUserId, createdAt`

- `GET /api/shops/{id}`（公开店铺）返回的 `ship*` 一律为空 / `null`，不暴露发货仓；
  只有商家自己（`/api/merchant/profile`）和平台后台能读到真实值。

**AdminMerchantView** = `MerchantView` + `ownerUsername`

**MerchantRequest**：

```json
{
  "name": "小张数码店",
  "logo": "https://...",
  "description": "店铺简介",
  "contactName": "张老板",
  "contactPhone": "13800000000"
}
```

- 店铺名全平台唯一；一个用户只能有一家店。
- 默认店铺 id=1「平台自营」由管理员处理消息，`ownerUserId=null`。

**MerchantRejectRequest**：`{ "reason": "资料不完整" }`

**ShipAddressRequest（发货地址）**：

```json
{
  "province": "浙江省",
  "city": "杭州市",
  "district": "西湖区",
  "address": "文三路 138 号",
  "lng": 120.11393,
  "lat": 30.27654
}
```

- 全部字段可空，传空即清空；`lng` / `lat` 必须成对，缺一视为未定位。
- 有坐标时虚拟物流从「店铺名 + 发货仓」出发；没有坐标时回退虚拟转运中心。
- 经度范围 `[-180, 180]`、纬度范围 `[-90, 90]`。

### 2.10 聊天

**ConversationView**：

| 字段 | 说明 |
|---|---|
| `id, merchantId, customerId` | 会话与双方 ID |
| `merchantName, merchantLogo` | 店铺信息 |
| `customerName, customerAvatar` | 顾客信息 |
| `lastMessageId, lastMessagePreview, lastMessageAt` | 最后一条消息 |
| `unread` | **当前身份**在这条会话里的未读数 |
| `peerOnline` | 顾客侧表示店铺是否在线（管理员连接算平台自营店在线） |
| `createdAt` | 会话创建时间 |

**ChatMessageView**：

`id, conversationId, senderUserId, senderType, contentType, content, card, createdAt`

- `senderType`：`CUSTOMER` / `MERCHANT`（双方自己发的）、`AGENT`（买小购替顾客发的通知）、
  `SYSTEM`（平台系统通知，如「订单已支付，请及时发货」；前端按居中系统提示渲染，不参与「我的消息」）。

- `TEXT`：`content` 是文本。
- `IMAGE`：`content` 是图片 URL（必须是系统 `chat/` 前缀）。
- `PRODUCT`：`card` 为商品快照。
- `ORDER`：`card` 为订单快照。
- `ORDER_CONFIRM`：商家自动发的订单确认快照（同一份订单 `card`）；顾客侧渲染「信息无误 / 修改地址」，发货前可改收货地址。

**商品卡片**

```json
{
  "productId": 1,
  "name": "商品名",
  "image": "https://...",
  "price": 66.00,
  "merchantId": 1,
  "status": 1
}
```

**订单卡片**

```json
{
  "orderId": 1,
  "orderNo": "202610201900001",
  "status": "PENDING_PAYMENT",
  "statusLabel": "待支付",
  "totalAmount": 66.00,
  "firstItemName": "商品名",
  "firstItemImage": "https://..."
}
```

**ChatMessagePage**：`{ records: ChatMessageView[], hasMore: boolean, peerLastReadMessageId: number/null }`

**ChatUnreadView**：`{ customerUnread: number, merchantUnread: number }`（全局未读总数）

**StartConversationRequest**：

```json
{ "merchantId": 1, "productId": 2, "orderId": null }
```

- `productId` / `orderId` 二选一，仅**新建会话**时自动发一张卡片。
- 平台自营店（id=1）允许发起，由管理员回复。

**SendChatMessageRequest**：

```json
{ "type": "TEXT", "text": "你好" }
{ "type": "IMAGE", "imageUrl": "http://localhost:9000/.../chat/x.png" }
{ "type": "PRODUCT", "productId": 1 }
{ "type": "ORDER", "orderId": 2 }
```

- `type` 决定使用哪个字段；卡片内容由服务端按 ID 查库生成，客户端不能伪造。
- 文本去空白后非空、≤2000 字。

**ChatReadRequest**：`{ "lastMessageId": 123 }`
**ChatStreamTicketView**：`{ "ticket": "uuid", "expiresInSeconds": 60 }`

---

## 3. 健康检查

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/health` | 公开 | 返回 `{status:"UP", time}` |

---

## 4. 认证

| 方法 | 路径 | 权限 | 请求体 | 返回 |
|---|---|---|---|---|
| POST | `/api/auth/register` | 公开 | `{username, password, nickname?}` | `LoginResponse` |
| POST | `/api/auth/login` | 公开 | `{username, password}` | `LoginResponse` |
| POST | `/api/auth/sms-code` | 公开 | `{phone}` | `SmsCodeView{code, expiresInSeconds}` |
| POST | `/api/auth/sms-login` | 公开 | `{phone, code}` | `LoginResponse` |
| GET | `/api/auth/me` | 登录 | — | `CurrentUser` |

- 注册：用户名 3–32 位；密码 **8–64 位，且必须同时包含字母和数字**；昵称 ≤32；
  **注册出来的角色固定是 CUSTOMER**。
- 登录不重新校验密码强度，兼容历史账号（演示账号 `123456` 仍可登录）。
- 限流：注册 5 次/分钟/IP；登录 10 次/分钟/IP。
- 商家身份只能通过入驻审核获得，不能注册时指定。

---

## 5. 用户中心

| 方法 | 路径 | 权限 | 请求 | 返回 |
|---|---|---|---|---|
| GET | `/api/user/profile` | 登录 | — | `ProfileView` |
| GET | `/api/badges` | 登录 | — | `BadgeView`（`cartCount` + `chat{customerUnread, merchantUnread}` + `claimableCoupons`） |
| PUT | `/api/user/profile` | 登录 | `{nickname, phone?}` | `ProfileView` |
| PUT | `/api/user/password` | 登录 | `{oldPassword, newPassword}` | `null` |
| POST | `/api/user/admin-invitation/accept` | 登录 | `{token}` | `null`（角色变为 ADMIN，需重新登录） |
| POST | `/api/user/avatar` | 登录 | multipart `file` | `ProfileView` |

- 改密码：`newPassword` 同样要求 **8–64 位且含字母和数字**；旧密码只要求正确，
  兼容历史弱密码。成功后服务端不吊销 JWT，前端应主动退出登录。
- 顶栏角标：登录后前端每 30 秒轮询一次 `/api/badges` 拿齐购物车数量、消息未读与可领券
  数量；各域自己的 `/api/cart/count`、`/api/chat/unread-count`、`/api/coupons` 仍保留给
  明细页。未登录时前端只刷新可领券数量（领券中心匿名可看）。
- 接受管理员邀请：要求当前登录用户就是邀请目标；邀请必须已由另一位管理员批准。
  成功后角色改为 ADMIN，旧 JWT 仍是 CUSTOMER，**必须重新登录**；token 一次性。
- 头像：jpg/jpeg/png/gif/webp，≤2MB，存 MinIO `avatars/`；限流 10 次/分钟/用户。

---

## 6. 收货地址

| 方法 | 路径 | 权限 | 请求 | 返回 |
|---|---|---|---|---|
| GET | `/api/addresses` | 登录 | — | `Address[]` |
| POST | `/api/addresses` | 登录 | `AddressRequest` | `Address` |
| PUT | `/api/addresses/{id}` | 登录 | `AddressRequest` | `Address` |
| DELETE | `/api/addresses/{id}` | 登录 | — | `null` |
| PUT | `/api/addresses/{id}/default` | 登录 | — | `null` |

- 只能操作自己的地址；越权/不存在统一 404。
- `isDefault=true` 时会把同用户其它地址的默认标记清掉；设默认接口幂等。

---

## 7. 分类（公开）

| 方法 | 路径 | 权限 | 参数 | 返回 |
|---|---|---|---|---|
| GET | `/api/categories` | 公开 | — | `CategoryNode[]`（树，仅启用分类） |

---

## 8. 商品（公开）

| 方法 | 路径 | 权限 | 参数 | 返回 |
|---|---|---|---|---|
| GET | `/api/products` | 公开 | `page=1, size=20, categoryId?, keyword?, brand?, merchantId?` | `PageResponse<Product>` |
| GET | `/api/products/brands` | 公开 | — | `BrandView[]`（品牌名 + 在售商品数，按数量降序） |
| GET | `/api/products/{id}` | 公开 | — | `Product`（含 specs/skus） |
| GET | `/api/products/{id}/stock` | 公开 | — | `StockView` |
| GET | `/api/products/{productId}/reviews` | 公开 | `page=1, size=5` | `PageResponse<ReviewView>` |
| GET | `/api/products/{productId}/reviews/summary` | 公开 | — | `ReviewSummary` |
| GET | `/api/products/{productId}/questions` | 公开 | `page=1, size=5, filter=all\|unanswered\|answered` | `PageResponse<ProductQuestionView>` |
| POST | `/api/products/{productId}/questions` | 登录 | `ProductQuestionRequest` | `null` |
| GET | `/api/products/{productId}/questions/{questionId}/answers` | 公开 | `page=1, size=5` | `PageResponse<ProductAnswerView>` |
| POST | `/api/products/{productId}/questions/{questionId}/answers` | 登录（须买过） | `ProductAnswerRequest` | `null` |

- 只返回上架商品、且店铺为 `ACTIVE`。
- 详情命中缓存后仍会校验店铺状态；店铺停用后商品立即不可见。
- `keyword` 同时匹配商品名与副标题；`merchantId` 用于店铺主页。
- 库存接口读 Redis 实时计数，不查库。

### 8.1 商品问答（问大家，V30）

**ProductQuestionRequest**：`{ "content": "支持双面打印吗？" }`（≤500 字）
**ProductAnswerRequest**：`{ "content": "支持，我用了半年。" }`（≤500 字）

**ProductQuestionView**：`id, content, userNickname, userAvatar, answerCount, createdAt, answers[]`
**ProductAnswerView**：`id, content, userNickname, userAvatar, createdAt`

- **提问**：任何登录用户，5 次/60s/用户；**回答**：必须买过该商品
  （订单状态 `PAID` / `SHIPPED` / `COMPLETED`），未购买返回 403，10 次/60s/用户。
- **阅读公开**，不要求登录；列表每条提问带最多 2 条回答预览（按 id 倒序）。
- `filter=unanswered|answered` 按 `answerCount` 筛；回答数在事务内原子递增。
- 问答与 `reviews` 完全分开：**不进入**商品评分、评分分布与好评率。
- 本版未做：晒图、点赞、举报、商家回复、管理端问答审核。

---

## 9. 购物车

| 方法 | 路径 | 权限 | 请求 | 返回 |
|---|---|---|---|---|
| GET | `/api/cart` | 登录 | — | `CartView` |
| GET | `/api/cart/count` | 登录 | — | `CartCountView` |
| POST | `/api/cart/items` | 登录 | `{productId, skuId, quantity}` | `CartView` |
| PUT | `/api/cart/items/{id}` | 登录 | `{quantity, selected}` | `CartView` |
| DELETE | `/api/cart/items/{id}` | 登录 | — | `CartView` |

- 同一 `skuId` 重复加购会累加数量（数据库唯一键）。
- 加购会校验商品上架、SKU 在售、店铺 `ACTIVE`、库存充足。
- 购物车行不存店铺 ID，由商品派生；商品归属变化不会留下脏行。
- 所有写操作返回整份购物车，前端直接替换本地状态即可。
- `/count` 是顶栏 30 秒轮询专用：只返回数量，走 Redis 缓存，最长旧 5 分钟；
  加购 / 改数量 / 删除 / 下单补账后立即失效。不会用它判断能否成交。

---

## 10. 订单、支付与售后

> **M31 下单异步补账**：`itsmygo.order-create.async=true`（默认）时，`POST /api/orders`
> 返回的订单状态是 `CREATING`（中文「创建中」）；前端需轮询 `GET /api/orders/{id}`，
> 直到 `PENDING_PAYMENT`（可支付）或 `CREATE_FAILED`（看 `createError`，提示重新下单）。
> `CREATING` 期间**不能支付、不能取消**；`async=false` 时行为与旧链路一致（直接待支付）。
> 状态机与失败补偿见 architecture §3.4.1 / implementation §3.36。

| 方法 | 路径 | 权限 | 参数/请求 | 返回 |
|---|---|---|---|---|
| GET | `/api/orders/token` | 登录 | — | `string`（一次性提交令牌） |
| POST | `/api/orders` | 登录 | `CreateOrderRequest` | `CheckoutView` |
| GET | `/api/orders` | 登录 | `page=1, size=10, previewLimit=3, status?, scope?` | `PageResponse<OrderView>` |
| GET | `/api/orders/{id}` | 登录 | — | `OrderView` |
| GET | `/api/orders/{id}/logistics` | 登录 | — | `LogisticsView \| null`（未发货为 null） |
| POST | `/api/orders/{id}/pay` | 登录 | — | `OrderView` |
| POST | `/api/orders/{id}/address` | 登录 | `{addressId}` | `OrderView` |
| POST | `/api/orders/{id}/cancel` | 登录 | — | `OrderView` |
| POST | `/api/orders/{id}/confirm` | 登录 | — | `OrderView` |
| POST | `/api/orders/{id}/refund` | 登录 | `RefundRequest` | `OrderView` |

- 只能操作自己的订单，越权一律 404。
- 下单限流 10 次/分钟/用户。
- **跨店拆单**：一次下单按店铺生成多个子订单，各自支付、取消、确认收货、退款。
- `status` 支持逗号分隔的多个枚举，如 `PAID,SHIPPED`。
- `scope=after-sale`：顾客端「退款/售后」范围 —— 订单状态 `AFTER_SALE` / `REFUNDING` /
  `REFUNDED`，或存在有效售后单（`PENDING_REVIEW` / `WAITING_RETURN` / `RETURN_SHIPPED` /
  `REFUNDED`；`REJECTED` / `CANCELLED` 不算；后者兼容上线前未切换状态的存量数据），
  此时忽略 `status`。列表项的 `afterSale` 带出售后单摘要，订单状态本身仍是单值。
- `previewLimit=0` 返回全部明细。
- 支付是模拟支付：直接改状态为 `PAID` 并写支付流水。
- **已支付订单不能取消**：`POST /cancel` 只允许 `PENDING_PAYMENT`；`PAID` 调取消返回
  `code=400`「已支付订单请申请退款/售后」，退款统一走售后单（`REFUND_ONLY`）。
- **支付成功后自动发订单确认卡**：商家身份在会话里发一条 `ORDER_CONFIRM` 卡片
  （订单号/商品/金额），顾客可「信息无误」或「修改地址」；确认只是聊天提醒，**不阻塞发货**。
- **发货前可改收货地址**：`POST /api/orders/{id}/address`，`addressId` 必须是当前用户
  自己的地址；仅 `PAID`（待发货）允许，`SHIPPED` 及之后返回 400。修改后订单
  `receiver / phone / address` 快照立即更新，并在会话里给商家发一条 `SYSTEM` 消息同步新地址。
- **支付成功会通知商家发货**：在「顾客—店铺」会话里插入一条 `SYSTEM` 消息
  （商家未读 +1、SSE 实时推给商家；平台自营店推给管理员）。通知在支付事务提交后执行，
  失败只记 WARN、**不影响支付结果**。
- 取消会回滚库存；使用了未过期优惠券会自动退回。
- 申请退款要求状态为 `PAID` / `SHIPPED` / `COMPLETED`，进入 `REFUNDING` 等审核。
- `RefundRequest`：`{ "reason": "商品有瑕疵" }`，`reason` 最多 200 字；
  顾客端强制填写，后端允许为空（智能体代申请 / 老客户端）；
  申请后订单回显 `refundReason / refundAppliedAt`，审核后回显 `refundHandledAt`。
- 下单失败会回补 Redis 预扣库存；令牌一次性消费，防重复提交。

**LogisticsView（虚拟物流）**

```json
{
  "orderNo": "20261021204818419865",
  "trackingNo": "SFVIRTUAL002",
  "carrier": "极速物流",
  "courierName": "赵师傅",
  "courierPhone": "13800001233",
  "status": "IN_TRANSIT",
  "statusLabel": "运输中",
  "shippedAt": "2026-10-21 20:48:20",
  "eta": "2026-10-21 20:50:20",
  "deliveredAt": "",
  "progress": 42,
  "originName": "杭州转运中心",
  "originLng": 120.15507,
  "originLat": 30.274084,
  "destAddress": "浙江省杭州市西湖区文三路 1 号",
  "timeline": [
    { "status": "PICKED_UP", "label": "已揽收", "time": "2026-10-21 20:48:20", "done": true },
    { "status": "IN_TRANSIT", "label": "运输中", "time": "2026-10-21 20:48:50", "done": true },
    { "status": "OUT_FOR_DELIVERY", "label": "派送中", "time": "2026-10-21 20:49:56", "done": false },
    { "status": "DELIVERED", "label": "已送达", "time": "2026-10-21 20:50:20", "done": false }
  ]
}
```

- 只有订单所属用户可读；未发货返回 `data: null`。
- `eta` 就是最终送达时间；到点后 `status=DELIVERED`、`deliveredAt=eta`。
- `originName` 可能是「XX 转运中心」（未配发货地址）或「店铺名 + 发货仓」
  （商家 / 平台自营配置了发货坐标）。
- `destAddress` 只给前端腾讯地图做地理编码，**不进入 agent 上下文**。

---

## 11. 收藏

| 方法 | 路径 | 权限 | 参数 | 返回 |
|---|---|---|---|---|
| GET | `/api/favorites` | 登录 | `page=1, size=12` | `PageResponse<FavoriteView>` |
| GET | `/api/favorites/{productId}/status` | 登录 | — | `boolean` |
| POST | `/api/favorites/{productId}` | 登录 | — | `null` |
| DELETE | `/api/favorites/{productId}` | 登录 | — | `null` |

**FavoriteView**：`id, productId, name, subtitle, mainImage, price, status, createdAt, merchantId, merchantName`

- 收藏/取消均幂等；商品不存在返回 404。

---

## 12. 浏览足迹

| 方法 | 路径 | 权限 | 参数 | 返回 |
|---|---|---|---|---|
| POST | `/api/footprints/{productId}` | 登录 | — | `null` |
| GET | `/api/footprints` | 登录 | `page=1, size=12` | `PageResponse<FootprintView>` |
| DELETE | `/api/footprints` | 登录 | — | `null` |

**FootprintView**：`id, productId, name, subtitle, mainImage, price, status, viewedAt, merchantId, merchantName`

- 同一商品只保留一行，重复浏览只更新时间。
- 每个用户最多保留最近 100 条。

---

## 13. 评价

| 方法 | 路径 | 权限 | 请求/参数 | 返回 |
|---|---|---|---|---|
| POST | `/api/reviews` | 登录 | `ReviewRequest` | `null` |
| GET | `/api/reviews/mine` | 登录 | `page=1, size=10` | `PageResponse<MyReviewView>` |

- 提交限流 5 次/分钟/用户。
- 仅已完成订单项可评；同一订单项不可重复评价。
- 提交后立即展示；管理员/商家可隐藏，但不会删除。

---

## 14. 优惠券（顾客）

| 方法 | 路径 | 权限 | 参数/请求 | 返回 |
|---|---|---|---|---|
| GET | `/api/coupons` | 公开 | — | `CouponView[]` |
| POST | `/api/coupons/{couponId}/claim` | 登录 | — | `null` |
| GET | `/api/coupons/mine` | 登录 | `page=1, size=10, status?` | `PageResponse<UserCouponView>` |
| GET | `/api/coupons/mine/available` | 登录 | `amount, merchantId?` | `UserCouponView[]` |

- 领券中心匿名可看；登录后 `claimed` 标记有效。
- 店铺券只在店铺 `ACTIVE` 时展示/可领；平台券不受店铺影响。
- 内部券（`visible=0`，签到宝箱专用）不展示，直接调 `claim` 返回 400「该优惠券不能直接领取」。
- 折扣券结算：按店铺小计 ×（1 - 折扣率）计算减免，保留 2 位四舍五入，最多减到 0 元。
- 重复领取 400；领完拒绝；过期券不展示。
- `available` 按金额筛选，并返回平台券 + 指定店铺的店铺券。
- 领取限流 10 次/分钟/用户。

---

## 15. 商户入驻与公开店铺

| 方法 | 路径 | 权限 | 请求/参数 | 返回 |
|---|---|---|---|---|
| POST | `/api/merchant-apply` | 登录 | `MerchantRequest` | `MerchantView` |
| GET | `/api/merchant-apply` | 登录 | — | `MerchantView` / `null` |
| POST | `/api/merchant-apply/logo` | 登录 | multipart `file` | `string`（URL） |
| GET | `/api/shops/{id}` | 公开 | — | `MerchantView` |

- 入驻：`PENDING` → 平台 `approve` → `ACTIVE`，用户角色变为 `MERCHANT`。
- 被驳回后可以修改资料重新提交；`PENDING`/`ACTIVE` 时不能重复申请。
- Logo 上传专门开放给申请人（此时还没有 MERCHANT 角色）：≤2MB，`merchants/` 前缀。
- 公开店铺接口只返回 `ACTIVE` 店铺。

---

## 16. 商家后台

> 以下接口均需要 `MERCHANT` 角色；`merchantId` 从登录身份推导，不信任请求参数。
> 跨店访问一律 404。

### 16.1 店铺资料

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/profile` | — | `MerchantView` |
| PUT | `/api/merchant/profile` | `MerchantRequest` | `MerchantView` |
| PUT | `/api/merchant/ship-address` | `ShipAddressRequest` | `MerchantView` |

- `/ship-address` 只改当前商家的发货地址，不改店铺资料；平台自营店的发货地址由
  `/api/admin/merchants/{id}/ship-address` 代设。

### 16.2 商品与 SKU

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/products` | `page=1, size=20, categoryId?, keyword?` | `PageResponse<Product>` |
| GET | `/api/merchant/products/{id}` | — | `Product` |
| POST | `/api/merchant/products` | `ProductRequest` | `Product` |
| PUT | `/api/merchant/products/{id}` | `ProductRequest` | `Product` |
| GET | `/api/merchant/products/{id}/skus` | — | `ProductSkuView` |
| PUT | `/api/merchant/products/{id}/skus` | `SkuSaveRequest` | `ProductSkuView` |
| PUT | `/api/merchant/products/{productId}/skus/{skuId}/stock` | `AdjustSkuStockRequest` | `ProductSku` |

- 商品归属不能跨店修改；只能看/改本店商品。
- SKU 保存是整组覆盖；已有 SKU 库存保持不变，补货走库存调整接口。
- 库存调整带 `expectedStock`，并发改过会拒绝。

### 16.3 订单

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/orders` | `page=1, size=10, status?` | `PageResponse<Order>` |
| GET | `/api/merchant/orders/{id}` | — | `OrderView` |
| POST | `/api/merchant/orders/{id}/ship` | `{trackingNo}` | `OrderView` |
| POST | `/api/merchant/orders/{id}/refund/approve` | — | `OrderView` |
| POST | `/api/merchant/orders/{id}/refund/reject` | — | `OrderView` |

- 只能操作本店订单；别家订单 404。
- 发货要求订单状态为 `PAID`；退款审核要求 `REFUNDING`。

### 16.4 店铺券

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/coupons` | `page=1, size=10, status?, keyword?` | `PageResponse<Coupon>` |
| POST | `/api/merchant/coupons` | `CouponRequest`（`merchantId` 会被强制为本店） | `Coupon` |
| PUT | `/api/merchant/coupons/{id}` | `CouponRequest` | `Coupon` |

### 16.5 评价

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/reviews` | `page=1, size=10, visible?, keyword?` | `PageResponse<AdminReviewView>` |
| PUT | `/api/merchant/reviews/{id}/visible` | `{visible}` | `null` |

### 16.6 文件上传

| 方法 | 路径 | 请求 | 返回 |
|---|---|---|---|
| POST | `/api/merchant/files/upload` | multipart `file` | `string`（URL） |

- 商品图：jpg/jpeg/png/gif/webp，≤5MB，`products/` 前缀。
- 限流 20 次/分钟/用户。

### 16.7 商家消息

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/chat/conversations` | `page=1, size=30` | `PageResponse<ConversationView>` |
| GET | `/api/merchant/chat/conversations/{id}` | — | `ConversationView` |
| GET | `/api/merchant/chat/conversations/{id}/messages` | `beforeId?, afterId?, size=30` | `ChatMessagePage` |
| POST | `/api/merchant/chat/conversations/{id}/messages` | `SendChatMessageRequest` | `ChatMessageView` |
| POST | `/api/merchant/chat/conversations/{id}/read` | `{lastMessageId}` | `number`（全局未读） |
| GET | `/api/merchant/chat/unread-count` | — | `ChatUnreadView` |

- **没有商家创建会话的接口**：商家只能回复，不能主动私信。
- 发送限流 30 次/分钟/用户。

### 16.8 经营看板

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/stats` | — | `MerchantDashboardView` |

- merchantId 只来自登录态，不能传参看别家数据。
- 今日/30 天 GMV 按 `paid_at` 且状态为 `PAID/SHIPPED/COMPLETED/REFUNDING`；
  订单数按 `created_at`；客单价 = 30 天 GMV / 已支付订单数。
- 待发货 = 当前 `PAID`，待退款 = 当前 `REFUNDING`；低库存 = 在售 SKU `stock <= 10`。
- 返回含 7 天趋势、热销 Top5、低库存前 6、最近 5 单；无新表。

---

## 17. 管理后台

> 以下接口均需要 `ADMIN` 角色。
> 默认店铺 id=1「平台自营」由管理员管理；平台消息也由管理员接收。

### 17.1 分类

| 方法 | 路径 | 请求 | 返回 |
|---|---|---|---|
| GET | `/api/admin/categories` | — | `CategoryNode[]`（含停用） |
| POST | `/api/admin/categories` | `CategoryRequest` | `Category` |
| PUT | `/api/admin/categories/{id}` | `CategoryRequest` | `Category` |
| DELETE | `/api/admin/categories/{id}` | — | `null` |

- 有子分类或已绑定商品时不能删除。

### 17.2 商户审核

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/merchants` | `page=1, size=10, status?, keyword?` | `PageResponse<AdminMerchantView>` |
| GET | `/api/admin/merchants/{id}/operations` | — | `AdminMerchantOperationsView` |
| POST | `/api/admin/merchants/{id}/approve` | — | `null` |
| POST | `/api/admin/merchants/{id}/reject` | `{reason}` | `null` |
| POST | `/api/admin/merchants/{id}/disable` | — | `null` |
| POST | `/api/admin/merchants/{id}/enable` | — | `null` |
| PUT | `/api/admin/merchants/{id}/ship-address` | `ShipAddressRequest` | `MerchantView` |

- 只有 `PENDING` 能通过/驳回；默认店铺不能审核/禁用/转让。
- 审核/禁用后对应的授权缓存立即失效。
- `ship-address` 可用于所有商户，包括平台自营（id=1）；平台自营没有店主账号，
  只能从这里设置发货地址。
- `AdminMerchantView` 额外带 `gmv30 / orders30 / refunding30 / onSaleProducts /
  lowStockSkus`；`operations` 返回 30 天 KPI、近 7 天趋势、热销商品 Top 5 与最近 5 笔订单。

### 17.3 商品与 SKU

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/products` | `page=1, size=20, categoryId?, keyword?, merchantId?, status?, lowStock?` | `PageResponse<Product>` |
| POST | `/api/admin/products` | `ProductRequest` + query `merchantId=1` | `Product` |
| PUT | `/api/admin/products/{id}` | `ProductRequest` | `Product` |
| POST | `/api/admin/products/backfill-thumbnails` | — | number（补生成缩略图的商品/SKU 条数） |
| PUT | `/api/admin/products/batch-status` | `{ids:[...], onSale}` | `number`（更新数量，最多 100 个） |
| DELETE | `/api/admin/products/{id}` | — | `null` |
| GET | `/api/admin/products/{id}/skus` | — | `ProductSkuView` |
| PUT | `/api/admin/products/{id}/skus` | `SkuSaveRequest` | `ProductSkuView` |
| PUT | `/api/admin/products/{productId}/skus/{skuId}/stock` | `AdjustSkuStockRequest` | `ProductSku` |
| POST | `/api/admin/products/rebuild-bloom` | — | `number`（重建数量） |

- 管理端可查看/管理全部店铺商品，并可按 `merchantId` 筛选。
- `status`：1 上架 / 0 下架；`lowStock=true` 只返回有 SKU `stock <= 10` 的商品。
- 批量上下架只改商品状态，更新后清商品详情缓存；单个商品仍可走 `PUT /{id}`。
- 新建商品默认归属平台自营（merchantId=1），也可显式指定。
- `DELETE /api/admin/products/{id}`：**有订单/售后/购物车/评价/问大家/收藏/足迹引用时返回
  `code=409`**，只允许删除无任何业务引用的商品；删除会同步清理 SKU、规格/规格值，
  图片对象不删。
- `rebuild-bloom` 用于修复手工 SQL/导入脚本写入、未进入布隆过滤器的商品。

### 17.4 订单

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/orders` | `page=1, size=10, status?, merchantId?, keyword?, dateFrom?, dateTo?` | `PageResponse<Order>` |
| GET | `/api/admin/orders/export` | 同上（不分页，最多 5000 条） | CSV 文件 |
| GET | `/api/admin/orders/{id}` | — | `OrderView` |
| POST | `/api/admin/orders/{id}/ship` | `{trackingNo}` | `OrderView`（**仅平台自营店订单**；第三方店铺订单返回 403，由商家自行发货） |
| POST | `/api/admin/orders/{id}/refund/approve` | — | `OrderView` |
| POST | `/api/admin/orders/{id}/refund/reject` | — | `OrderView` |
| POST | `/api/admin/orders/cancel-expired` | `minutes=30` | `number`（取消数量） |

- 平台保留全平台订单的查看、发货、退款审核权限。
- 超时未支付订单会由 RabbitMQ 延迟消息自动取消（默认 30 分钟），数据库扫描兜底；
  `cancel-expired` 仍保留，用于手动清理存量 / 调整阈值。
- `keyword` 同时匹配订单号 / 收货人 / 电话 / 运单号；`dateFrom` / `dateTo` 为
  `YYYY-MM-DD`，按下单时间过滤（含首尾两天）。
- `export` 返回 `text/csv;charset=UTF-8`，带 UTF-8 BOM（Excel 中文不乱码），
  列：订单号、下单时间、支付时间、状态、店铺、用户 ID、收货人、电话、金额、
  优惠、物流单号、退款原因、退款申请时间、退款处理时间。
- `cancel-expired` 当前是手动触发；传 `minutes` 表示取消创建超过该分钟数且未支付的订单。

### 17.5 优惠券

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/coupons` | `page=1, size=10, enabled?, keyword?, merchantId?` | `PageResponse<Coupon>` |
| POST | `/api/admin/coupons` | `CouponRequest` | `Coupon` |
| PUT | `/api/admin/coupons/{id}` | `CouponRequest` | `Coupon` |

- 可建平台券（`merchantId=null`）或指定店铺券。
- 可建满减券（`AMOUNT`）或折扣券（`RATE`，`discountRate` 0–1）；已有领取记录的券不能改类型。
- 不提供删除；停用后不再可领，已领的券仍可用。
- 列表会包含 `visible=0` 的签到内部券，可用关键字过滤。

### 17.6 评价

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/reviews` | `page=1, size=10, visible?, keyword?, merchantId?` | `PageResponse<AdminReviewView>` |
| PUT | `/api/admin/reviews/{id}/visible` | `{visible}` | `null` |

### 17.7 文件上传

| 方法 | 路径 | 请求 | 返回 |
|---|---|---|---|
| POST | `/api/admin/files/upload` | multipart `file` | `string`（URL） |

- 商品图，规则同商家上传。

### 17.8 平台消息（平台自营店）

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/chat/conversations` | `page=1, size=30` | `PageResponse<ConversationView>` |
| GET | `/api/admin/chat/conversations/{id}` | — | `ConversationView` |
| GET | `/api/admin/chat/conversations/{id}/messages` | `beforeId?, afterId?, size=30` | `ChatMessagePage` |
| POST | `/api/admin/chat/conversations/{id}/messages` | `SendChatMessageRequest` | `ChatMessageView` |
| POST | `/api/admin/chat/conversations/{id}/read` | `{lastMessageId}` | `number`（全局未读） |
| GET | `/api/admin/chat/unread-count` | — | `ChatUnreadView` |

- 只暴露 `merchant_id=1` 的会话；普通商家会话一律 404。
- 所有正常状态的管理员共同接收平台自营店消息；管理员 SSE 连接算平台自营店在线。
- 管理员不能调用顾客侧的**会话/消息接口**（`/api/chat/conversations/**`）；
  `unread-count`、`stream-ticket`、`stream`、`files/upload` 仍可正常使用。

### 17.9 数据概览

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/dashboard` | — | `AdminDashboardView` |

- `AdminDashboardView`：`todayGmv / todayOrders / todayPaidOrders /
  pendingShipments / pendingRefunds / pendingMerchants / lowStockSkus /
  totalUsers / activeMerchants / onSaleProducts / trend / pendingShipmentOrders /
  pendingRefundOrders / pendingMerchantList / lowStockList`。
- 今日成交额按 `paid_at` 当天、状态 `PAID / SHIPPED / COMPLETED / REFUNDING` 求和；
  低库存阈值为 `stock <= 10`；待办列表各取最新 5 条。
- `trend` 固定返回最近 7 天，没有成交的日期补 0。

### 17.10 用户管理

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/users` | `page=1, size=10, keyword?, role?, status?` | `PageResponse<AdminUserView>` |
| POST | `/api/admin/users/{id}/disable` | — | `Result<Void>` |
| POST | `/api/admin/users/{id}/enable` | — | `Result<Void>` |

- `keyword` 模糊匹配用户名 / 昵称 / 手机号；`role` 取 CUSTOMER/MERCHANT/ADMIN；
  `status` 取 1 正常 / 0 禁用。
- `AdminUserView` 不含密码：`id/username/nickname/phone/avatar/status/role/merchantId/
  createdAt/updatedAt`。
- 不能禁用当前登录账号；不能禁用最后一个活跃管理员。
- 禁用后旧 JWT 在下一次请求时失效（AuthIdentityResolver 缓存立即 evict），
  登录接口也会拒绝已禁用账号。

### 17.11 操作审计

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/audit-logs` | `page=1, size=10, keyword?, action?, result?, dateFrom?, dateTo?` | `PageResponse<AdminAuditView>` |

- 只读接口，不提供新增 / 修改 / 删除。
- `keyword` 匹配操作人 / 摘要 / 目标 ID / traceId / IP；`result` 取 SUCCESS/FAILED；
  日期按创建时间（`created_at`）过滤，含首尾两天。
- `AdminAuditView`：`id/actorUserId/actorUsername/action/targetType/targetId/summary/
  result/errorMessage/ip/userAgent/traceId/detail/createdAt`。
- 管理端写操作由 AOP 记录；`@Valid` 参数校验失败、401/403 不进入审计。

### 17.12 知识库导入

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| POST | `/api/admin/knowledge/upload` | multipart `files`（产品：PDF/Markdown 可多个；政策：单个 `.md`）+ `force=false` + `knowledgeBase=product|policy` + `policyKey=terms|privacy|refund|merchant` | `KnowledgeUploadResult` |
| GET | `/api/admin/knowledge/documents` | — | `KnowledgeDocumentList` |
| GET | `/api/admin/knowledge/tasks/{taskId}` | — | `KnowledgeTaskStatus` |
| DELETE | `/api/admin/knowledge/documents/{fileTitle}` | — | `null` |

- 仅 ADMIN；Java 带 `AGENT_IMPORT_KEY`（默认复用 `AGENT_GRPC_KEY`）代理到
  rag_helper 的 8001，浏览器不直连 agent。
- 政策上传：`knowledgeBase=policy` 时必须恰好一个 `.md`，`policyKey` 为空时按文件名推导；
  Java 先用 `PlatformPolicyParser` 解析并覆盖 MySQL 原文/章节，再带参数转发 8001；
  政策不写产品文档去重记录，也不出现在 `/documents` 列表。
- `KnowledgeUploadResult`：`message, taskIds[], duplicates[], failed[]`；
  `duplicates[]` 含 `filename/fileTitle/itemName/chunkCount/status/importedAt`，
  `failed[]` 含 `filename/reason`。
- `KnowledgeTaskStatus`：`taskId/status/doneList/runningList`，阶段名已是中文；
  前端轮询直到 `completed` / `failed`。
- `KnowledgeDocumentList`：`total, documents[]`；
  文档字段 `fileTitle/itemName/chunkCount/importedAt/status/kgEntities`。
- 扩展名在 Java 侧先校验；单文件上限 200MB（multipart 全局上限），
  商品图上传仍在 `StorageService` 单独限制 5MB。
- 上传 / 撤回写 `admin_audit_logs`（`KNOWLEDGE_UPLOAD` / `KNOWLEDGE_REVOKE`）；
  上传限流 5 次/60s/用户。撤回不可恢复。

### 17.12.1 知识缺口（2026-11-06）

Java 只做**鉴权代理**，缺口聚合、聚类、周报与 FAQ 草稿都在 rag_helper 的 8001 执行。
草稿**不会自动入库**：必须人工核实后调 `/publish` 才进知识库。

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/knowledge-gaps` | `days=7`（1–90）、`minCount=1`（1–1000） | `KnowledgeGapListView`（按频次降序） |
| GET | `/api/admin/knowledge-gaps/report` | `days=7` | `KnowledgeGapReportView`（Markdown） |
| POST | `/api/admin/knowledge-gaps/draft` | `{gapIds[], days?, title?}`（1–20 个缺口） | `KnowledgeGapDraftView`（**不入库**） |
| POST | `/api/admin/knowledge-gaps/status` | `{gapIds[], status, note?}` | `{updated, status}` |
| POST | `/api/admin/knowledge-gaps/publish` | `{title, markdown, gapIds[]?}` | `{taskId, fileTitle, statusUpdated, note}` |

- 仅 ADMIN；`status` 取 `pending|published|resolved|ignored`。
- `KnowledgeGapView`：`gapId/question/count/firstAt/lastAt/products[]/local/web/status/statusNote`；
  `gapId` 由 rag_helper 对归一化问题算出，**状态回写必须原样回传**。
- 草稿生成走一次模型调用（限流 5 次/60s/用户）；发布走导入链路（限流 3 次/60s/用户），
  返回的 `taskId` 用 `GET /api/admin/knowledge/tasks/{taskId}` 查导入进度。
- 草稿必须一级标题开头；同一草稿重复发布会 409（按内容哈希去重）。
- 草稿生成 / 发布 / 状态回写都写 `admin_audit_logs`（`KNOWLEDGE_GAP_*`）。

### 17.13 管理员邀请

| 方法 | 路径 | 请求/参数 | 返回 |
|---|---|---|---|
| POST | `/api/admin/invitations` | `{username}` | `AdminInvitationView`（**含一次性 token**） |
| GET | `/api/admin/invitations` | `status?` | `AdminInvitationView[]`（不含 token） |
| POST | `/api/admin/invitations/{id}/approve` | — | `AdminInvitationView` |
| POST | `/api/admin/invitations/{id}/revoke` | — | `AdminInvitationView` |

- 仅 ADMIN；只能邀请角色为 `CUSTOMER` 且状态正常的账号。
- 发起人**不能批准自己的邀请**，必须由另一位管理员批准。
- 状态：`PENDING_APPROVAL → APPROVED → ACCEPTED`，另有 `REVOKED` / `EXPIRED`。
- token 只存 SHA-256，明文只在创建响应出现一次；有效期默认 24 小时
  （`ADMIN_INVITE_EXPIRY_HOURS`）。
- 发起 / 批准 / 撤回写 `admin_audit_logs`；接受由用户接口写入 `ADMIN_INVITE_ACCEPT`。

**AdminInvitationView**：`id/targetUserId/targetUsername/targetNickname/
invitedBy/inviterUsername/approvedBy/approverUsername/status/expiresAt/approvedAt/
acceptedAt/createdAt`，创建响应额外带 `token`。

### 17.14 智能体评测（M26）

Java 只做**鉴权代理**，评测执行与结果文件都在 rag_helper；不新增 gRPC RPC。

| 方法 | 路径 | 参数/请求 | 返回 |
|---|---|---|---|
| GET | `/api/admin/agent-eval/cases` | — | `AgentEvalCasesView` |
| POST | `/api/admin/agent-eval/cases` | `AgentEvalCaseCreateRequest` | `AgentEvalCaseView` |
| POST | `/api/admin/agent-eval/runs` | `AgentEvalRunRequest` | `AgentEvalJobView` |
| GET | `/api/admin/agent-eval/jobs` | `limit=10`（1–20） | `AgentEvalJobListView` |
| GET | `/api/admin/agent-eval/jobs/{id}` | — | `AgentEvalJobView` |
| POST | `/api/admin/agent-eval/jobs/{id}/stop` | — | `AgentEvalJobView` |
| GET | `/api/admin/agent-eval/results` | `limit=50`（1–100） | `AgentEvalResultListView` |
| GET | `/api/admin/agent-eval/results/{name}` | — | `AgentEvalResultView` |

**AgentEvalRunRequest**：`cases?`（≤100 个用例 id）、`limit?`（0–100）、`runs?`（1–10）、
`web?`、`keep?`；`cases` 为空时按 `limit` 取前 N 条。`/runs` 限流 3 次/60s/用户。

**AgentEvalCaseCreateRequest**：`id?`（≤64，留空自动生成 `custom_xxxxxxxx`）、
`question`（必填，≤2000）、`category`（必填）、`doc?`、`context?`、
`source?`（`real|constructed`，默认 `constructed`）、`goldChunks?`（≤100 个，
**按字符串传**：Milvus 主键是 18 位 INT64，超出 JS 安全整数范围）、`expectedOutcome?`
（默认 `answered`）。`/cases` 限流 10 次/60s/用户。

**AgentEvalJobView**：`id, status, createdAt, startedAt, finishedAt, elapsedMs,
params{caseIds, limit, runs, web, keep, caseCount, judgeModel}, total, done,
currentCase, percent, result{jsonl, report, summary}, error, warnings[]`

**AgentEvalCasesView**：`items[]{id, question, category, doc, source, expectedOutcome,
hasGold, custom}, judgeModel, configErrors[], warnings[]`

**AgentEvalResultListView**：`items[]{name, report, rows, size, mtime}`；
**AgentEvalResultView**：`name, kind, rows[], summary, report, reportContent`
（`rows` / `summary` 保留 agent 的 claims/evidence 结构，Java 不重复建模）。

- 仅 ADMIN；`AGENT_EVAL_KEY` 不填时复用 `AGENT_GRPC_KEY`；agent 不可达 / 非 2xx
  转成可读业务错误。
- 启动、停止、新建用例分别写 `AGENT_EVAL_RUN` / `AGENT_EVAL_STOP` /
  `AGENT_EVAL_CASE_CREATE` 审计。
- 停止是**协作式**：当前用例跑完后退出，已产出的结果保留。

---

## 18. 顾客聊天

| 方法 | 路径 | 权限 | 请求/参数 | 返回 |
|---|---|---|---|---|
| POST | `/api/chat/conversations` | 顾客 | `StartConversationRequest` | `ConversationView` |
| GET | `/api/chat/conversations` | 顾客 | `page=1, size=30` | `PageResponse<ConversationView>` |
| GET | `/api/chat/conversations/{id}` | 顾客 | — | `ConversationView` |
| GET | `/api/chat/conversations/{id}/messages` | 顾客 | `beforeId?, afterId?, size=30` | `ChatMessagePage` |
| POST | `/api/chat/conversations/{id}/messages` | 顾客 | `SendChatMessageRequest` | `ChatMessageView` |
| POST | `/api/chat/conversations/{id}/read` | 顾客 | `{lastMessageId}` | `number`（全局未读） |
| GET | `/api/chat/unread-count` | 登录 | — | `ChatUnreadView` |
| POST | `/api/chat/stream-ticket` | 登录 | — | `ChatStreamTicketView` |
| GET | `/api/chat/stream` | 票据 | query `ticket` | `text/event-stream` |
| POST | `/api/chat/files/upload` | 登录 | multipart `file` | `string`（URL） |

规则与约束：

- 每家店 × 每个顾客只有一条会话，重复发起返回同一条。
- 新建会话可带 `productId` 或 `orderId`，自动发一张对应卡片；重复点「联系卖家」不会重复发。
- 卡片归属校验：商品/订单必须属于该店铺；订单还必须属于该顾客。
- 商家离线仍可发送（留言），界面显示离线状态。
- 店铺停用后：可读历史，发送返回 400。
- 图片必须来自本系统 `chat/` 前缀，外链 400；图片 ≤5MB。
- 房间参与者以外的人访问会话一律 404。
- 限流：创建会话 10 次/分钟、发消息 30 次/分钟、票据 20 次/分钟、图片上传 20 次/分钟。

### 18.1 SSE 连接流程

1. `POST /api/chat/stream-ticket`（带 JWT）拿到 `ticket`，有效期 60 秒，**一次性消费**。
2. `GET /api/chat/stream?ticket=...` 建立 SSE。EventSource 不能带 Authorization，所以用票据。
3. 前端断线后必须 `close()`、重新取票、指数退避重连；旧的 ticket 已失效。
4. 服务端每 25 秒发一次注释心跳 `: ping`。

连接建立后立即收到：

```text
event: connected
data: {"userId":1,"customerUnread":0,"merchantUnread":0}
```

### 18.2 SSE 事件

| event | data | 说明 |
|---|---|---|
| `connected` | `{userId, customerUnread, merchantUnread}` | 连接建立，带全局未读 |
| `message` | `{scope, message, conversation, unread}` | 新消息；`scope` 为接收方身份，`unread` 为接收方全局未读 |
| `read` | `{conversationId, readerType, lastReadMessageId}` | 对端已读回执 |
| `presence` | `{merchantId, online}` | 店铺在线状态变化；管理员连接算平台自营店在线 |

> SSE 连接表存在单实例内存中；多实例部署需要 Redis Pub/Sub 或粘性会话。

---

## 19. 客服智能体「买小购」

> Java 经 gRPC 调用 rag_helper 的 Agent 服务（内网 8003）；浏览器只跟 Java 说话。
> 客服对话使用 **POST + SSE 流式响应**，不是 EventSource ——
> 每次对话的事件流只属于这次调用，POST 可以直接带 Authorization。

### 19.1 接口

| 方法 | 路径 | 权限 | 请求/参数 | 返回 |
|---|---|---|---|---|
| POST | `/api/agent/converse` | 登录 | `{sessionId?, message, formResult?}` | `text/event-stream` |
| POST | `/api/agent/stop` | 登录 | `{sessionId, runId}` | `boolean` |
| GET | `/api/agent/history` | 登录 | `sessionId, limit=20` | `AgentHistoryView` |
| GET | `/api/agent/events` | 登录 | — | `text/event-stream`（`connected` / `session-updated`） |
| GET | `/api/agent/sessions` | 登录 | `limit=20` | `AgentSessionView[]` |
| DELETE | `/api/agent/sessions/{sessionId}` | 登录 | — | `boolean` |
| GET | `/api/agent/preferences` | 登录 | — | `AgentPreferenceView` |
| PUT | `/api/agent/preferences` | 登录 | `{webSearchEnabled, streamEnabled}` | `AgentPreferenceView` |

- `sessionId` 为空表示新会话；Java 生成 UUID 并记录归属，在 `start` 事件里返回。
- `message` 去空白后非空、≤2000 字。
- `formResult` 可选，会话内表单回传（方案 A），形如
  `{"formId":"form-xxx","values":{"reason":"商品质量问题"}}`；普通文本对话不传。
  老客户端不传等价于 `null`，Java 不会报错。Java 把它转成 gRPC
  `ConverseRequest.form_result` 转发，**不落库**。
  **一次性消费由 Java 做**（在转发前）：Redis `its-my-go:agent:form:{userId}:{formId}`
  SETNX，TTL 固定 660 秒（拿不到表单的 `expiresInSeconds`，按 600+60 计，不超过 1 小时）。
  SETNX 失败直接回 SSE `error`（`FORM_ALREADY_SUBMITTED`），**不调 agent**；
  历史里回放的旧表单不参与消费（只有 Converse 的 `formResult` 才消费）。
  Redis 不可用时**降级放行**（记日志后照常转发），由 agent 侧的 `form_id` 校验与业务幂等兜底。
  `values.reason` 还会按售后原因字典校验，不在字典内回 `FORM_INVALID`、不转发；
  `refund_reason` 表单的 `options` 为空时由 Java 用 `AfterSaleService.reasons()` 补全
  （见 §19.3）。
- 会话归属在 Java 侧校验：Stop / History / 带 sessionId 的 Converse，
  只要 `session_id + user_id` 不匹配就返回 404。
- `/api/agent/sessions` 返回当前用户的历史会话（跨设备可用），按最近活跃倒序；
  agent 与 Java 两层都按用户过滤，**不会返回别人的会话**。只有产生过消息的会话才会出现。
- 删除会话：先校验归属（越权一律 404，不泄露会话是否存在），会话正在回复中返回 429；
  然后删 agent 侧消息 / 归属 / 检查点，取消该会话 `PENDING_CONFIRM` 的 `agent_actions`，
  最后删 Java `agent_sessions` 归属行。`query_runs`（内部审计 / 知识缺口报表）保留，
  不回显给用户；删除后 `GET /api/agent/history` 返回 404。会话本来没有消息时幂等成功。
  **删除不可恢复，前端必须二次确认。**
- 同一会话正在回复时再次发起对话，返回 429。
- `GET /api/agent/events`（D61）：AI 会话实时更新订阅。SSE 事件 `connected` 表示连接建立，
  `session-updated`（data `{sessionId}`）表示该会话有新的后台消息（目前是订单回访）。
  只推信号、不推消息内容，前端收到后自行调 `/api/agent/history` 刷新；30 秒心跳
  （注释帧 `: ping`），30 分钟连接超时后由前端重连；单实例内存推送，多实例部署不跨实例广播。
- 限流：Conversation 10 次/分钟/用户。
- Agent 服务不可用时，应用照常运行，对话流里返回 `AGENT_UNAVAILABLE`。

**AgentSessionView**

```json
{
  "sessionId": "64fef1ae81ef4f8fa91b6a4807cf885e",
  "title": "联想拯救者r9000p进水了怎么办？",
  "count": 4,
  "lastAt": "2026-10-20T12:47:05+00:00"
}
```

- `title`：该会话第一条 user 消息（超 30 字截断）。
- `lastAt`：最近活跃时间（agent 侧 ObjectId 时间，UTC）。

**AgentHistoryView**

```json
{
  "messages": [
    {
      "role": "user",
      "text": "打印机怎么装墨盒？",
      "images": [],
      "ts": "2026-10-20 20:23:29",
      "traces": []
    },
    {
      "role": "assistant",
      "text": "……",
      "images": [{ "url": "https://...", "caption": "图注" }],
      "ts": "2026-10-20 20:23:32",
      "traces": [
        { "kind": "delegate", "agent": "product-kb", "detail": "检索产品手册" },
        { "kind": "reply", "agent": "", "detail": "生成回复（N 字符）" }
      ]
    }
  ]
}
```

- `traces` 是该轮执行流；老消息没有 trace，返回空数组。
- `products` 是该轮导购推荐的商品卡；老消息没有 products，返回空数组。
  前端历史消息默认折叠成一行「执行过程 · N 步」，点击展开全部步骤。
- `forms` 是该轮下发的会话内表单；老消息没有 forms，返回空数组。
  历史里的表单是**只读回放**：前端禁用输入与提交，提示「仅展示」。

**FormRequest**（`final.forms[]` / `history.messages[].forms[]`）

```json
{
  "formId": "form-20261107-abc123",
  "formType": "refund_reason",
  "title": "请选择退款原因",
  "description": "提交后买小购会为你发起退款申请",
  "fields": [
    {
      "name": "reason",
      "label": "退款原因",
      "type": "select",
      "required": true,
      "placeholder": "请选择",
      "defaultValue": "",
      "options": [
        { "value": "商品质量问题", "label": "商品质量问题" },
        { "value": "不想要了", "label": "不想要了" }
      ]
    }
  ],
  "submitLabel": "提交",
  "expiresInSeconds": 600,
  "meta": { "orderNo": "20261107171247343993" }
}
```

- `type` 取 `text` / `number` / `select` / `date`；`select` 必有 `options`。
  `refund_reason` 的 `reason` 选项**由 Java 补全**（AI 侧只下发空 `options`）：
  取售后原因字典 `GET /api/after-sales/reasons` 里启用中的原因，`value`/`label` 都用中文
  展示名 —— 回传值最终会写进订单 `refund_reason`，用稳定编码会让用户看到内部值。
- `meta` 是 agent 侧上下文（例如订单号），**前端不渲染**，回传时不需要带上 ——
  服务端按 `form_type` + 自己保存的 `meta` 拼工具参数。
- 流式 `final.forms` 可交互；`GetHistory` 的 `forms` 只读。
- 首批 `form_type` 只有 `refund_reason`，字段 `reason`（select，必填）。

### 19.2 Converse SSE 事件

`POST /api/agent/converse` 的响应为 `text/event-stream`，帧格式与普通 SSE 一致：

```text
event: trace
data: {"kind":"delegate","agent":"product-kb","detail":"检索产品手册"}
```

| event | data |
|---|---|
| `start` | `{sessionId, runId}` |
| `trace` | `{kind, agent, detail}`（`kind`：delegate/tool/result/reply/node） |
| `delta` | `{delta}`（一期通常不出现，前端仍兼容） |
| `usage` | `{calls, failed, totalTokens, cost, elapsedMs, unpricedCalls}` |
| `final` | `{answer, images:[{url,caption}], products:[ProductCard], forms:[FormRequest], webOnly}` |
| `error` | `{code, message, retryable}` |
| `done` | `{reason: "final" / "stopped" / "error"}` |

错误码：

| code | 含义 | 可重试 |
|---|---|---|
| `AGENT_UNAVAILABLE` | 客服服务不可用 | 是 |
| `AGENT_TIMEOUT` | 响应超时 | 是 |
| `AGENT_AUTH_FAILED` | 客服服务鉴权失败 | 否 |
| `AGENT_BUSY` | 客服繁忙 | 是 |
| `AGENT_ERROR` | 其它客服错误 | 是 |
| `FORM_ALREADY_SUBMITTED` | 表单已提交过（Redis 一次性消费失败），本轮未调 agent | 否 |
| `FORM_INVALID` | 表单值非法（如退款原因不在售后原因字典内），本轮未调 agent | 否 |

说明：

- 服务端每 20 秒发一次 SSE comment 心跳（`: ping`）。
- 收到 `final` 后仍可能继续收到 `usage`，最后以 `done` 结束。
- 用户点停止 / 客户端断开时，Java 会用 `runId` 调 gRPC `Stop`。
- 该流**不自动重连、不自动重试**；失败由用户重新发送。
- 反代（Nginx）需 `proxy_buffering off; proxy_read_timeout 300s;`。

**会话内表单的提交**：`final.forms` 渲染成卡片；用户填完点提交后，前端只带
`{formId, values}` 作为**下一轮** `POST /api/agent/converse` 的 `formResult`，本轮卡片
立即置灰。Java 的 `message` 仍必填，前端会用「已提交：<表单标题>」作为本轮消息。
服务端校验通过后直接调对应工具（`refund_reason` → `/internal/agent/actions/refund`，
`address_edit` → `/internal/agent/actions/address`），并产生下一轮回复。
`address_edit` 的 6 个字段都是普通文本输入，前端表单卡片通用渲染，无需额外适配。

### 19.3 内部工具接口（agent 专用，非浏览器接口）

agent 服务在对话过程中需要实时数据时，会反向回调 Java 的内部接口。
**只在内网使用，浏览器不调用**；路径由 `SecurityConfig` 放行，鉴权完全由
每轮对话签发的票据承担。

| 方法 | 路径 | 鉴权 | 请求 | 返回 |
|---|---|---|---|---|
| POST | `/internal/agent/orders/query` | `X-Agent-Ticket` | `{orderNo?, status?, keyword?, limit?}` | `AgentOrderView[]` |
| POST | `/internal/agent/after-sales/query` | `X-Agent-Ticket` | `{afterSaleNo?, orderNo?, status?, limit?}` | `AgentAfterSaleView[]` |
| POST | `/internal/agent/catalog/products` | `X-Agent-Ticket` | `{keyword?, categoryId?, priceMin?, priceMax?, sort?, limit?}` | `AgentProductView[]` |
| GET | `/internal/agent/catalog/all` | `X-Agent-Ticket` | `limit=100` | `AgentProductView[]` |
| GET | `/internal/agent/catalog/categories` | `X-Agent-Ticket` | — | `CategoryNode[]` |
| GET | `/internal/agent/catalog/addresses` | `X-Agent-Ticket` | — | `AgentAddressView[]` |
| GET | `/internal/agent/profile` | `X-Agent-Ticket` | — | `UserProfileView` |
| POST | `/internal/agent/actions/order` | `X-Agent-Ticket` | `{addressId?, items:[{productId,skuId,quantity}]}` | `AgentActionView` |
| POST | `/internal/agent/actions/address` | `X-Agent-Ticket` | `{addressId, receiver, phone, province, city, district, detail}` | `AgentActionView` |
| POST | `/internal/agent/actions/refund` | `X-Agent-Ticket` | `{orderNo, reason?}` | `AgentActionView` |
| POST | `/internal/agent/actions/urge-shipment` | `X-Agent-Ticket` | `{orderNo}` | `AgentActionView` |
| POST | `/internal/agent/actions/urge-shipment/send` | `X-Agent-Ticket` | `{actionNo}` | `AgentActionView` |
| POST | `/internal/agent/actions/urge-refund` | `X-Agent-Ticket` | `{orderNo}` | `AgentActionView` |
| POST | `/internal/agent/actions/urge-refund/send` | `X-Agent-Ticket` | `{actionNo}` | `AgentActionView` |
| POST | `/internal/agent/watches` | `X-Agent-Ticket` | `{orderNo, event}`（`event` ∈ `SHIPPED` / `REFUNDED`） | `AgentWatchView` |

- 商品搜索：`sort` 取 `recommend`（默认，有货优先 + 销量/评分）/ `sales` /
  `price_asc` / `price_desc` / `newest`；`limit` 默认 5、上限 10。
- `AgentProductView` 带 `price / totalStock / sales / rating / reviewCount /
  merchantName / categoryName / skus`；`/catalog/all` 是语义索引的全量入口（上限 100）。
- 商品目录**不做 text2sql**：模型只选筛选参数，SQL 由 Java 固定生成。
- **用户画像**：`GET /internal/agent/profile` 按票据用户实时聚合已支付订单（净额减退款）、
  Top 品类/品牌、价格带、近期足迹、收藏与平均评分；Redis 缓存 30 分钟，无订单/足迹/收藏
  时 `coldStart=true`。只返回聚合结论，不返回订单号、地址、聊天原文；导购子智能体使用这份
  `UserProfileService`。
- **订单查询（D60）**：`orders/query` 的 `keyword` 按订单项商品名模糊匹配当前用户的订单
  （与 `orderNo` 同时传时订单号优先）；售后查询 `after-sales/query` 按 `afterSaleNo`
  （AS 开头）/ `orderNo` / `status` 查当前用户的售后单，返回售后状态、金额、商品与进度时间，
  不返回收货人 / 电话 / 地址。

- 商品搜索返回商品与 SKU（skuId / specText / price / stock），供 agent 落到具体规格。
- 地址只返回当前票据用户自己的；下单 / 退款申请的准备接口只落 `PENDING_CONFIRM` 草稿，
  **不执行**；催发货 / 催退款例外：prepare 校验通过后立即发送平台通知（见 §19.4）。
- 同用户 + 同 session 准备新下单草稿时，会先把仍 `PENDING_CONFIRM` 的旧 `CREATE_ORDER`
  草稿置 `CANCELLED`（payload 完全相同则直接复用旧卡，幂等），保证聊天区只保留最新一张。
- **address_edit**：`/actions/address` 复用 `PUT /api/addresses/{id}` 的更新逻辑，
  只改票据用户自己的地址（越权按「不存在」返回 404）。返回 `AgentActionView`，
  `data.summary.address = {id, receiver, address}`（`address` = 省 + 市 + 区 + 详细地址），
  供 agent 直接复述；地址修改**即时生效**，没有待确认动作。请求不带 `isDefault`，
  内部工具不会改动用户的默认地址标记。
- **退款原因**：`/actions/refund` 的 `reason`（≤200 字）来自会话内表单，Java 把它写进
  草稿 `payload_json` 与 `summary.refundReason`；确认退款时以草稿里的 reason 构造
  `RefundRequest`，最终写入订单 `refund_reason`（参与商家确认与催退款文案）。
  老草稿没有 reason 时回退为「通过买小购申请退款」。同一订单已有未过期的待确认草稿时
  返回原卡片；若本次带新 reason，则更新草稿并以最新一次为准。
- 确认必须走 §19.4 的浏览器接口，agent 不能确认。
- 催发货 / 催退款**免确认**：`/actions/urge-shipment`、`/actions/urge-refund`
  校验动作归属 / 订单状态 / 10 分钟冷却后，立即给商家写 `URGE_SHIPMENT` /
  `URGE_REFUND` 站内通知（平台自营店通知全部管理员），不写入顾客—商家会话；
  返回的 `AgentActionView` 已是 `SUCCEEDED`（失败为 `FAILED` + `errorMessage`）。
- `/actions/urge-shipment/send`、`/actions/urge-refund/send` 仅为升级前遗留
  `PENDING_CONFIRM` 草稿的确认链路保留；V49 已把旧催办草稿统一置 `CANCELLED`，
  新流程不再调用。这两个接口只给 agent 用，浏览器不能直接调用。
- **订单进展关注（M32）**：`/internal/agent/watches` 只落关注，不执行订单动作；
  `event=SHIPPED` 要求订单当前 `PAID`，`event=REFUNDED` 要求当前 `REFUNDING`；
  已到达目标状态（已发货 / 已退款）、已取消或状态不可达时返回 400 + 可读原因；
  同一用户 + 订单 + `event` 已有 `PENDING` 关注时直接返回原记录（幂等）。
  返回 `AgentWatchView{actionNo, orderNo, event, status, expiresAt}`；会话 id 取自
  `X-Agent-Ticket`，模型不能指定。关注触发后 Java 经 gRPC 内部事件
  `order-watch-fired` 让 agent 写一条 assistant 历史；退款完成另发
  `AGENT_FOLLOWUP` 通知（发货复用 `ORDER_SHIPPED`）。

- 票据由 Java 在每次 `POST /api/agent/converse` 时签发：
  Redis `its-my-go:agent:tool-ticket:{uuid}`，TTL 10 分钟；
  经 gRPC metadata `x-agent-tool-ticket` 下发给 agent，**不进模型上下文**。
- 请求体**没有 userId**：Java 从票据解析用户，模型无法指定他人。
- `orderNo` 为空时返回最近订单；`status` 逗号分隔；`limit` 默认 5、上限 10。
- 别人的订单返回空数组（不泄露存在性）。
- 响应**不含**收货人、电话、地址，只给订单号、状态、店铺、金额、物流单号、时间与商品行。
- 票据缺失 / 过期 → `{"code":401,"message":"工具票据无效或已过期"}`。

**AgentOrderView**

```json
{
  "orderNo": "20261019151614788725",
  "status": "SHIPPED",
  "statusLabel": "待收货",
  "merchantName": "商家A数码店",
  "totalAmount": "66.00",
  "trackingNo": "SFMERCHANTA001",
  "createdAt": "2026-10-19 15:16:14",
  "paidAt": "2026-10-19 15:16:30",
  "shippedAt": "2026-10-19 15:17:02",
  "logistics": {
    "status": "IN_TRANSIT",
    "statusLabel": "运输中",
    "eta": "2026-10-21 20:50:20",
    "carrier": "极速物流",
    "courierName": "赵师傅",
    "progress": 42
  },
  "items": [
    { "productName": "商家A测试商品", "specText": "颜色:黑色", "quantity": 1, "unitPrice": "66.00" }
  ]
}
```

**ProductCard**（final / 历史里的导购商品卡）

```json
{
  "productId": "1655",
  "name": "兄弟 HAK 180 烫金机",
  "image": "",
  "price": "1999.00",
  "stock": "4",
  "sales": "92",
  "rating": "",
  "merchantName": "平台自营",
  "specText": "",
  "categoryName": "办公设备"
}
```

- 最终回复里的 `products` 只保留回复实际引用到的商品（`/product/{id}` 或商品名）；
  历史消息同样返回该字段。

### 19.4 待确认动作（浏览器确认接口）

| 方法 | 路径 | 权限 | 请求 / 参数 | 返回 |
|---|---|---|---|---|
| GET | `/api/agent/actions` | 登录 | `sessionId` | `AgentActionView[]` |
| PUT | `/api/agent/actions/{actionNo}/order-draft` | 登录 | `{addressId, items:[{productId,skuId,quantity}]}` | `AgentActionView` |
| POST | `/api/agent/actions/{actionNo}/reprepare` | 登录 | — | `AgentActionView`（新草稿） |
| POST | `/api/agent/actions/{actionNo}/confirm` | 登录 | — | `AgentActionView` |
| POST | `/api/agent/actions/{actionNo}/cancel` | 登录 | — | `AgentActionView` |

- 确认接口**只收 actionNo**，业务参数全部来自服务端快照；客户端无法在确认时
  偷改数量 / 地址 / 金额。
- **已取消/已过期的下单草稿可以重新下单**：`POST /reprepare` 复用原快照
  （地址+商品行）重新走 prepare 校验/计价，生成一张**新的**待确认草稿（actionNo 不同），
  原草稿保持已取消；仅本人可操作。
- **待确认的下单草稿可以修改**：`PUT /order-draft` 只接受 `PENDING_CONFIRM` 的
  `CREATE_ORDER` 动作，复用 prepare 的库存/上下架/地址校验并**重新计价**；
  改完仍是同一张草稿（actionNo 不变），确认时按最新快照执行。已确认/已取消/已过期不能改；
  `items[].skuId` 可换成同商品的其他在售 SKU（卡片会拉商品 SKU 展示下拉），换商品本身
  仍需取消后重新发起。agent 重新 prepare 同会话新草稿时，旧待确认草稿会自动取消。
- 只有动作所属用户能确认 / 取消；别人的动作一律 404。
- 状态：`PENDING_CONFIRM / EXECUTING / SUCCEEDED / FAILED / CANCELLED / EXPIRED`。
- 列表接口返回前会按订单当前状态覆盖 `result` 里的 `status / statusLabel`；
  支付、发货、退款后卡片会自动更新，不依赖动作执行时的快照。
- 有效期默认 600 秒（`AGENT_ACTION_EXPIRY_SECONDS`）；过期后确认返回 EXPIRED，不执行。
- 双击确认幂等：条件更新只有一个请求会进入 EXECUTING。
- 限流：confirm / cancel 10 次/60s/用户；总开关 `AGENT_ACTIONS_ENABLED=false`。
- 下单成功后的 `result.orders[]` 带 `id / orderNo / status / statusLabel / totalAmount`，
  前端据此给「去支付」入口；支付仍走 `POST /api/orders/{id}/pay`。
- `CREATE_ORDER` 成功后 Java 会触发 agent 内部事件 `order-confirmed`，agent 写入一条
  assistant 历史（订单号 / 应付金额；不写易变状态，状态以订单详情页为准）；
  该通知失败不影响订单创建。
- 智能下单暂不支持优惠券。

**AgentActionView**

```json
{
  "actionNo": "8f6f...",
  "type": "CREATE_ORDER",
  "status": "PENDING_CONFIRM",
  "summary": {
    "address": { "id": 1582, "receiver": "李雷", "phone": "139...", "address": "北京市..." },
    "groups": [
      {
        "merchantId": 1,
        "merchantName": "平台自营",
        "items": [
          { "productName": "兄弟 HAK 180 烫金机", "specText": "", "quantity": 1,
            "unitPrice": "1999.00", "subtotal": "1999.00", "image": "" }
        ],
        "subtotal": "1999.00",
        "discount": "0.00",
        "total": "1999.00"
      }
    ],
    "itemCount": 1,
    "originalAmount": "1999.00",
    "discountAmount": "0.00",
    "totalAmount": "1999.00",
    "note": "确认后生成待支付订单，支付请在订单详情页完成；智能下单暂不支持优惠券。"
  },
  "result": null,
  "errorMessage": "",
  "expiresAt": "2026-10-21T13:17:00",
  "createdAt": "2026-10-21T13:07:00"
}
```

退款动作的 `summary` 是 `{orderNo, merchantName, status, statusLabel, totalAmount, items, note}`；
成功后的 `result` 是 `{orderId, orderNo, status, statusLabel, note}`。

催发货动作（`type=URGE_SHIPMENT`）的 `summary` 是
`{orderNo, merchantName, status, statusLabel, totalAmount, itemCount, items, note}`；
成功后的 `result` 是
`{orderId, orderNo, merchantName, status, statusLabel, note}`。
prepare 返回时动作已是 `SUCCEEDED`（失败为 `FAILED`）：只有待发货（`PAID`）且未发货的
订单能催；同一订单并发 prepare 由 Redis 锁防重，成功发送后 10 分钟内不能重复催同一单；
发送前会再次校验状态，商家已发货（待收货）则动作失败且不发送通知。
商家端铃铛收到 `type=URGE_SHIPMENT`、标题「买家催发货」的站内通知，点击直达订单；
不再写顾客—商家会话，也不再有确认卡片。

催退款动作（`type=URGE_REFUND`）的 `summary` 是
`{orderNo, merchantName, status, statusLabel, totalAmount, refundReason,
refundAppliedAt, itemCount, items, note}`；成功后的 `result` 是
`{orderId, orderNo, merchantName, status, statusLabel, refundReason,
refundAppliedAt, note}`（不再返回聊天消息 `messageId`）。
prepare 返回时动作已是 `SUCCEEDED`（失败为 `FAILED`）：只有退款中（`REFUNDING`）的订单能催；
已退款（`REFUNDED`）返回「商家已处理退款，无需再催」；发送前重新校验，商家已处理 / 驳回
则动作失败且不发送通知。商家端铃铛收到 `type=URGE_REFUND`、标题「买家催退款」的站内通知，
点击直达订单；10 分钟冷却规则与催发货相同。

### 19.5 客服设置（2026-11-07）

顾客在客服面板标题栏的齿轮按钮里改两个开关，服务端按用户持久化；
**没保存过时返回默认值，不会给用户预插一行**。

| 开关 | 字段 | 默认 | 说明 |
|---|---|---|---|
| 联网搜索 | `webSearchEnabled` | `true` | 允许联网查询最新信息；默认开，与旧行为一致 |
| 流式输出 | `streamEnabled` | `false` | 流式下发**最终回复**；默认关，关闭时 agent 只推 `final`。工具轮次的中间文本不回放（避免生成结束被 final 整段替换） |

- `GET /api/agent/preferences` → `{webSearchEnabled, streamEnabled}`
- `PUT /api/agent/preferences`：body 同上，**两个字段全量必传**（`@NotNull`，缺任何一个 → 400），
  返回保存后的值；同一用户重复保存是覆盖（upsert），不会产生第二行。
- 两个接口都要求顾客登录，未登录 401。
- 保存在下一轮 `POST /api/agent/converse` 生效：Java 读取当前用户设置，写进 gRPC
  `ConverseRequest.enable_web_search` / `ConverseRequest.stream`（proto 的 optional 字段）。
  老客户端 / 未设置时后端仍按默认值下发，行为与旧版一致（联网开、流式关）。
- `stream=true` 时 agent 会推**最终回复**的若干 `delta` 事件（见 §19.2；中间工具轮次文本不推），前端追加后再由 `final` 整段替换；
  `final` 到达时用 `final.answer` 覆盖占位文本，避免重复。

```json
{ "webSearchEnabled": true, "streamEnabled": false }
```

### 19.6 平台政策（2026-11-10）

政策原文以 MySQL 为事实源，供官网政策页与 agent 政策问答使用；接口公开只读。

- `GET /api/policies` → `data: [{policyKey,title,category,version,sectionCount,updatedAt}]`
  只返回 `ACTIVE` 政策，`sectionCount` 为该政策章节数。
- `GET /api/policies/{policyKey}` → `data: {policyKey,title,category,version,effectiveAt,updatedAt,sections:[{sectionNo,heading,content}]}`
  章节按 `section_no` 升序；不存在 → HTTP 200 + `code=404`。
- `policyKey` 取值：`terms`（用户协议）、`privacy`（隐私政策）、`refund`（退换货与售后政策）、`merchant`（商家入驻与经营规范）。
- 首次启动由 `PlatformPolicySeedRunner` 从 `docs/policies/*.md` 解析入库；库中已有政策时跳过，不覆盖后续管理端修改。
- 管理端知识库页面通过上述接口展示「平台政策库」tab，本章节只读，不做在线编辑。

---

## 20. 限流汇总

| 场景 | 接口 | 限制 | 维度 |
|---|---|---|---|
| 注册 | `POST /api/auth/register` | 5 次/60s | IP |
| 登录 | `POST /api/auth/login` | 10 次/60s | IP |
| 发短信验证码 | `POST /api/auth/sms-code` | 5 次/60s | IP（另同号 60s 冷却） |
| 验证码登录 | `POST /api/auth/sms-login` | 10 次/60s | IP |
| 头像上传 | `POST /api/user/avatar` | 10 次/60s | 用户 |
| 下单 | `POST /api/orders` | 10 次/60s | 用户 |
| 提交评价 | `POST /api/reviews` | 5 次/60s | 用户 |
| 领券 | `POST /api/coupons/{id}/claim` | 10 次/60s | 用户 |
| 通用上传 | admin/merchant/merchant-apply 上传 | 20 次/60s | 用户 |
| 创建会话 | `POST /api/chat/conversations` | 10 次/60s | 用户 |
| 发聊天消息 | `POST .../messages` | 30 次/60s | 用户 |
| SSE 票据 | `POST /api/chat/stream-ticket` | 20 次/60s | 用户 |
| 聊天图片 | `POST /api/chat/files/upload` | 20 次/60s | 用户 |
| 客服对话 | `POST /api/agent/converse` | 10 次/60s | 用户 |
| 智能动作确认 / 取消 | `POST /api/agent/actions/{actionNo}/confirm\|cancel` | 10 次/60s | 用户 |
| 商品提问 | `POST /api/products/{productId}/questions` | 5 次/60s | 用户 |
| 商品回答 | `POST /api/products/{productId}/questions/{questionId}/answers` | 10 次/60s | 用户 |
| 接受管理员邀请 | `POST /api/user/admin-invitation/accept` | 10 次/60s | 用户 |
| 启动智能体评测 | `POST /api/admin/agent-eval/runs` | 3 次/60s | 用户 |
| 新建评测用例 | `POST /api/admin/agent-eval/cases` | 10 次/60s | 用户 |
| 知识库上传 | `POST /api/admin/knowledge/upload` | 5 次/60s | 用户 |
| 知识缺口草稿 | `POST /api/admin/knowledge-gaps/draft` | 5 次/60s | 用户 |
| 知识缺口发布 | `POST /api/admin/knowledge-gaps/publish` | 3 次/60s | 用户 |
| 申请售后 | `POST /api/after-sales` | 10 次/60s | 用户 |
| 售后凭证上传 | `POST /api/after-sales/evidence` | 10 次/60s | 用户 |

触发限流返回 `{"code":429,"message":"请求过于频繁，请稍后再试","data":null}`（HTTP 200）。

---

## 21. 上传约束

| 用途 | 接口 | 大小 | 存储前缀 | 允许格式 |
|---|---|---|---|---|
| 商品图 | `/api/admin/files/upload`、`/api/merchant/files/upload` | ≤5MB | `products/` | jpg/jpeg/png/gif/webp |
| 头像 | `/api/user/avatar` | ≤2MB | `avatars/` | 同上 |
| 店铺 Logo | `/api/merchant-apply/logo`、商家资料上传 | ≤2MB | `merchants/` | 同上 |
| 聊天图片 | `/api/chat/files/upload` | ≤5MB | `chat/` | 同上 |
| 售后凭证 | `/api/after-sales/evidence` | ≤5MB | `aftersales/` | 同上 |

- 上传成功返回**同源相对路径**（默认 `/its-my-go-product-images/{prefix}...`）：
  开发由 Vite、生产由前端 Nginx 反代到 MinIO。**不要把绝对地址写进数据库** ——
  换 IP / 换域名后历史图片会全部失效（2026-11-05 的故障即此原因，见 HANDOFF §5.39）。
- 聊天消息只接受 `chat/` 前缀的图片 URL，拒绝外部链接。

---

## 22. 典型调用示例

**登录**

```bash
curl -X POST http://localhost:8080/api/auth/login \
  -H "Content-Type: application/json" \
  -d '{"username":"testuser","password":"123456"}'
```

**带 token 查询我的订单**

```bash
curl "http://localhost:8080/api/orders?page=1&size=10" \
  -H "Authorization: Bearer <token>"
```

**从商品页发起会话**

```bash
curl -X POST http://localhost:8080/api/chat/conversations \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{"merchantId":2,"productId":1677}'
```

**商家回复**

```bash
curl -X POST http://localhost:8080/api/merchant/chat/conversations/1/messages \
  -H "Authorization: Bearer <merchant-token>" \
  -H "Content-Type: application/json" \
  -d '{"type":"TEXT","text":"在的"}'
```

**与买小购对话（SSE，-N 关闭缓冲）**

```bash
curl -N -X POST http://localhost:8080/api/agent/converse \
  -H "Authorization: Bearer <token>" \
  -H "Content-Type: application/json" \
  -d '{"message":"hello, what can you do?"}'
```

---

## 23. 售后（M30）

> 状态机、金额口径与业务规则见 [requirements.md](requirements.md) §2.5；
> 旧的整单退款接口 `/api/orders/{id}/refund` 仍保留（兼容历史数据），新入口一律走售后单。

### 23.1 顾客

| 方法 | 路径 | 权限 | 请求 / 参数 | 返回 |
|---|---|---|---|---|
| GET | `/api/after-sales/reasons` | 登录 | — | `AfterSaleReasonView[]`（启用的原因字典） |
| POST | `/api/after-sales/evidence` | 登录 | multipart `file`（≤5MB 图片） | string（同源相对路径） |
| POST | `/api/after-sales` | 登录 | `AfterSaleApplyRequest` | `AfterSaleView` |
| GET | `/api/after-sales` | 登录 | `page=1, size=10, status?, orderId?` | `PageResponse<AfterSaleView>` |
| GET | `/api/after-sales/{id}` | 登录 | — | `AfterSaleView` |
| POST | `/api/after-sales/{id}/cancel` | 登录 | — | `AfterSaleView`（仅待审核 / 待退货可撤销） |
| POST | `/api/after-sales/{id}/ship-back` | 登录 | `{ trackingNo, carrier? }` | `AfterSaleView`（仅待买家退货可用） |

### 23.2 商家

| 方法 | 路径 | 请求 / 参数 | 返回 |
|---|---|---|---|
| GET | `/api/merchant/after-sales` | `page, size, status?` | `PageResponse<AfterSaleView>` |
| GET | `/api/merchant/after-sales/stats` | — | `AfterSaleStatsView`（按状态计数） |
| GET | `/api/merchant/after-sales/{id}` | — | `AfterSaleView` |
| POST | `/api/merchant/after-sales/{id}/approve` | — | `AfterSaleView` |
| POST | `/api/merchant/after-sales/{id}/reject` | `{ reason }` | `AfterSaleView` |
| POST | `/api/merchant/after-sales/{id}/confirm-received` | — | `AfterSaleView`（退货退款确认收货后立刻退款） |

### 23.3 管理端

| 方法 | 路径 | 请求 / 参数 | 返回 |
|---|---|---|---|
| GET | `/api/admin/after-sales` | `page, size, status?, keyword?`（单号 / 订单号） | `PageResponse<AfterSaleView>` |
| GET | `/api/admin/after-sales/stats` | — | `AfterSaleStatsView` |
| GET | `/api/admin/after-sales/{id}` | — | `AfterSaleView` |
| POST | `/api/admin/after-sales/{id}/approve` | — | `AfterSaleView`（平台介入，写审计） |
| POST | `/api/admin/after-sales/{id}/reject` | `{ reason }` | `AfterSaleView`（写审计） |
| POST | `/api/admin/after-sales/{id}/confirm-received` | — | `AfterSaleView`（写审计） |
| GET | `/api/admin/after-sale-reasons` | — | `AfterSaleReasonView[]`（含停用） |
| POST | `/api/admin/after-sale-reasons` | `AfterSaleReasonRequest` | `AfterSaleReasonView`（写审计） |
| PUT | `/api/admin/after-sale-reasons/{id}` | `AfterSaleReasonRequest` | `AfterSaleReasonView`（写审计） |

### 23.4 数据结构

**AfterSaleApplyRequest**：`{ orderId, type: REFUND_ONLY|RETURN_REFUND, reasonCode,
reasonText?(≤200), evidenceImages?(≤3), items: [{ orderItemId, quantity }] }`
（退货退款只允许已发货 / 已完成订单；同一订单项「申请中 + 已退」数量不能超过购买数量。）

**AfterSaleView**：`id, afterSaleNo, orderId, orderNo, userId, merchantId, merchantName,
type, typeLabel, status, statusLabel, reasonCode, reasonLabel, reasonText, evidenceImages[],
applyAmount, refundAmount, rejectReason, returnTrackingNo, returnCarrier, reviewDeadline,
reviewedAt, shippedBackAt, receivedAt, refundedAt, cancelledAt, createdAt, items[],
timeline[{time, title, detail}], canApprove, canReject, canConfirmReceived, canCancel, canShipBack`

**AfterSaleItem**：`id, afterSaleId, orderItemId, productId, skuId, productName, productImage,
specText, unitPrice, quantity, refundAmount, createdAt`

**AfterSaleReasonView**：`id, code, label, sort, status(1 启用 / 0 停用)`
**AfterSaleStatsView**：`counts: { 状态: 数量 }, total`

### 23.5 状态与金额规则

- 状态：`PENDING_REVIEW → WAITING_RETURN → RETURN_SHIPPED → REFUNDED`，
  另有 `REJECTED` / `CANCELLED`；仅退款审核通过即 `REFUNDED`。
- 金额 = 订单项单价 × 退款数量，优惠按订单**等比分摊**，尾差归最后一次退款；
  **只有整单全部退完才退回优惠券**，部分退款不退券。
- 商家 48h 未审核自动同意；退货 7 天未确认自动确认收货并退款（`itsmygo.after-sale.*` 可配）。
- 审核类动作都是 CAS（并发点两次只成功一次）；申请时锁订单行防同一订单项并发超量。

## 24. 个人消费报告

> 数据全部来自 `orders` / `order_items` 现有数据，只读聚合，**不新增表、不调用模型**。
> 金额统一返回**两位小数字符串**（如 `"358.00"`），避免前端浮点误差。

### 24.1 统计口径

- 期间：`period=month`（默认当月）/ `year`（默认当年）；`date` 可选：
  - 按月传 `YYYY-MM`（如 `2026-11`），按年传 `YYYY`（如 `2026`）；
  - 格式不合法返回 `code=400`。
- 「已支付订单」：`paid_at` 落在期间内，且状态属于
  `PAID / SHIPPED / COMPLETED / REFUNDING / REFUNDED`。
- `paidAmount = SUM(total_amount)`；`refundedAmount = SUM(refunded_amount)`；
  `netAmount = paidAmount - refundedAmount`；`discountAmount = SUM(discount_amount)`；
  `avgOrderAmount = paidAmount / orderCount`（两位小数）。
- 排行按金额降序各取 Top3；`monthly` 仅按年查询返回，只含有订单的月份（前端补满 12 个月）。

### 24.2 顾客接口

| 方法 | 路径 | 权限 | 请求/参数 | 返回 |
|---|---|---|---|---|
| GET | `/api/reports/consumption` | 登录 | `period=month\|year`、`date?` | `ConsumptionReportView` |

只返回当前登录用户的数据。

### 24.3 agent 内部接口

| 方法 | 路径 | 鉴权 | 请求/参数 | 返回 |
|---|---|---|---|---|
| GET | `/internal/agent/reports/consumption` | `X-Agent-Ticket` | `period=month\|year`、`date?` | `Result<ConsumptionReportView>` |

- 票据由 Java 在每轮 Converse 时签发，接口**只返回票据对应用户的数据**，请求里没有 userId。
- 无票据 / 票据过期返回 `code=401`。
- rag_helper 的 `get_consumption_report(period, date)` 工具即调用此接口，字段名与本结构一致。

### 24.4 ConsumptionReportView

```json
{
  "label": "2026年11月",
  "orderCount": 3,
  "paidAmount": "358.00",
  "refundedAmount": "0.00",
  "netAmount": "358.00",
  "discountAmount": "20.00",
  "avgOrderAmount": "119.33",
  "categories": [{ "name": "办公设备", "amount": "199.00", "count": 2 }],
  "merchants": [{ "name": "平台自营", "amount": "358.00" }],
  "topProducts": [{ "name": "RS-12 数字万用表", "amount": "318.00", "count": 2 }],
  "monthly": [{ "month": "2026-11", "amount": "358.00" }]
}
```

| 字段 | 说明 |
|---|---|
| `label` | 期间文案：`2026年11月` / `2026年` |
| `orderCount` | 已支付订单数 |
| `paidAmount` | 实付金额合计 |
| `refundedAmount` | 已退款金额合计 |
| `netAmount` | 净支出 = 实付 - 已退 |
| `discountAmount` | 优惠金额合计 |
| `avgOrderAmount` | 单笔均价；无订单为 `0.00` |
| `categories` | 品类 Top3，`count` 为件数 |
| `merchants` | 店铺 Top3 |
| `topProducts` | 商品 Top3（按下单快照名） |
| `monthly` | 按月消费；仅 `period=year` 有值 |

空数据返回 `orderCount=0`、金额 `"0.00"`、排行与 `monthly` 空数组。

## 25. 站内通知（商家端 / 管理端 / 顾客端，2026-11-08，2026-11-09 扩展）

> 登录即可访问；只能读写自己的通知。未读数由前端 30s 可见轮询，不建常驻 SSE。

### 25.1 通知列表

`GET /api/notifications?limit=20`（`limit` 1–50，默认 20）

`
{ "code": 200, "data": {
  "unreadCount": 2,
  "items": [ {
    "id": 12, "type": "ORDER_PAID", "title": "新订单待发货",
    "content": "订单 2026... 已支付，金额 ¥99.00，请及时发货。",
    "link": "/merchant/orders?orderId=123",
    "read": false, "createdAt": "2026-11-08T11:20:00"
  } ]
} }
`

- `link` 直接指向业务详情：订单 `?orderId=`、售后 `?afterSaleId=`、商家审核
  `?merchantId=`、评测任务 `?jobId=`；前端页面读取查询参数后自动打开对应详情抽屉/弹窗。
  历史数据的旧 `keyword=<订单号>` 链接已由 V38 回填为 `?orderId=<id>`，点击同样直达。

### 25.2 未读数

`GET /api/notifications/unread-count` → `data: 2`

### 25.3 标记单条已读

`POST /api/notifications/{id}/read` → `data: 1`（已是已读/不存在返回 0，幂等）

### 25.4 全部已读

`POST /api/notifications/read-all` → `data: 3`（本次置为已读的条数）

### 25.5 通知类型

`ORDER_PAID` / `URGE_SHIPMENT` / `URGE_REFUND` / `AFTER_SALE_APPLIED` / `AFTER_SALE_RESULT`（商家）；
`ORDER_SHIPPED`（下单顾客，link `/order/{id}`）；
`AGENT_FOLLOWUP`（已建立订单关注的顾客，退款完成时发送，link `/user/messages/agent?sessionId=...`）；
`AFTER_SALE_RESULT`（售后申请顾客，link `/after-sale/{id}`，与商家侧同类型、不同接收人）；
`MERCHANT_APPLY` / `AGENT_EVAL_DONE`（管理员）。平台自营店的商家侧通知发给全部管理员。

## 26. 权限（RBAC，2026-11-08）

> 管理端菜单/按钮按权限码显隐，但**后端才是授权边界**；rbac 开关默认关闭。

### 26.1 当前身份权限

`GET /api/auth/permissions`（登录；非管理员返回空列表）

```
{ "code": 200, "data": {
  "roles": ["CUSTOMER_SERVICE"],
  "permissions": ["admin:dashboard:view", "admin:order:view", "admin:aftersale:view", "admin:aftersale:handle", "admin:user:view", "admin:chat:view", "admin:chat:reply", "admin:notification:view"]
} }
```

### 26.2 行为约定

- 管理端接口按 `@PreAuthorize(hasAuthority('admin:...'))` 校验；无权限 → HTTP 200 + `code=403`
  （与业务异常统一走 body.code，前端拦截器按 code 处理）；
- `itsmygo.rbac.enabled=false`（默认）：管理员拥有全部权限码，行为与旧版一致；
- 管理员无角色行（历史数据）：按 SUPER_ADMIN 兼容；
- 商家/顾客不参与该权限码体系，仍用 `hasRole + 归属校验`；
- 权限变更后权限缓存 60s 内生效（`RbacService.evict` 可立即失效）。

## 27. 商品归档清理（2026-11-08）

`POST /api/admin/products/cleanup?dryRun=true`（ADMIN + `admin:product:manage`，进审计）

```
{ "code": 200, "data": {
  "dryRun": true,
  "archiveCandidates": 3,   // 待归档（下架超过 180 天）
  "archived": 0,            // dry-run 恒为 0；执行时为实际归档数
  "purgeCandidates": 1,     // 可物理清理（归档满 30 天且无引用）
  "purged": 0,              // dry-run 恒为 0；执行时为实际清理数
  "skippedReferenced": 2    // 有订单/售后/评价/收藏等引用，跳过物理删除
} }
```

- 默认配置 `PRODUCT_CLEANUP_ENABLED=false`、`PRODUCT_CLEANUP_DRY_RUN=true`；
- 有候选/执行时给管理员发站内通知（`PRODUCT_CLEANUP`）；
- 重新上架会清空 `archived_at`；物理删除不可恢复。

## 28. 活动中心与抽奖（2026-11-27）

### 管理端（ADMIN；`/api/admin/**` 已由 SecurityConfig 限制，写操作进审计）

> RBAC 权限码（`RBAC_ENABLED=true` 时生效，V43）：查看 `admin:activity:view`，
> 新建/编辑/状态/奖项 `admin:activity:manage`。

| 方法 | 路径 | 请求 | 返回 |
|---|---|---|---|
| GET | `/api/admin/activities` | — | `ActivityView[]` |
| POST | `/api/admin/activities` | `ActivityRequest` | `ActivityView` |
| PUT | `/api/admin/activities/{id}` | `ActivityUpdateRequest` | `ActivityView` |
| PUT | `/api/admin/activities/{id}/status` | `{status}`：1 进行中 / 2 已结束 | `ActivityView` |
| GET | `/api/admin/activities/{id}/prizes` | — | `LotteryPrizeView[]` |
| POST | `/api/admin/activities/{id}/prizes` | `{name, image, prizeType, couponId, level, weight, stock}` | `LotteryPrizeView` |
| PUT | `/api/admin/activities/{id}/prizes/{prizeId}` | 同上 | `LotteryPrizeView` |
| DELETE | `/api/admin/activities/{id}/prizes/{prizeId}` | — | `Result<Void>` |
| GET | `/api/admin/activities/{id}/records` | `page` / `size`（中奖记录） | `PageResponse<LotteryRecordAdminView>` |
| PUT | `/api/admin/activities/claims/{claimId}/ship` | `{trackingNo}`：实物奖品发货 | `LotteryClaimView` |

`ActivityRequest`：`{type, name, description, primaryColor, coverImage, startAt, endAt}`；
`type` 目前只支持 `LOTTERY`，创建后不可改；`endAt` 传 `null` / 不传表示**无限期**，
此时只校验 `startAt`，活动从开始时间起长期有效，直到管理端手动结束。

`ActivityView`：`id, type, typeLabel, name, description, primaryColor, coverImage,
status, statusLabel, startAt, endAt, createdAt`；`endAt` 为 `null` 表示无限期。

`LotteryPrizeView`：`id, activityId, name, image, prizeType, couponId, level, weight,
stock, remainingStock, createdAt`

`LotteryRecordAdminView`：`id, activityId, userId, username, prizeId, prizeName,
prizeType, prizeCode, drawnAt, claim`（`claim` 仅实物奖品有，见 `LotteryClaimView`）

`LotteryClaimView`：`id, status, statusLabel, receiverName, receiverPhone,
receiverAddress, trackingNo, shippedAt`

- `prizeType` 取 `COUPON` / `PHYSICAL`（不传默认 `PHYSICAL`）；`COUPON` 必须带 `couponId`。
- 券类奖品只能选**平台券**，且券有效期必须覆盖活动结束时间；中奖后自动发到用户「我的优惠券」。
  无限期活动没有结束时间，跳过这条覆盖校验，券按自身有效期发放。
- `image` 是奖品实物图 URL（可空）；`weight` 越大越容易中，小额券配更高权重。
- `stock` 是初始库存；`remainingStock` 是 Redis 奖池实时剩余（Redis 不可用时为 null）。
- 开始时间必须早于结束时间；已结束的活动不能再添加奖项；奖项子资源只对 `LOTTERY` 开放。
- 奖项可编辑、可删除（`admin:activity:manage`，写审计 `LOTTERY_PRIZE_UPDATE` / `LOTTERY_PRIZE_DELETE`）：
  - 调库存时 Redis 奖池按差量同步（加库存补新码、减库存移走未发出的码），
    新库存小于已中出数量返回 400。
  - 奖项已有中奖记录时：不能修改奖品类型（400），不能删除（409）。
- 实物领取单状态 `PENDING_ADDRESS → PENDING_SHIPMENT → SHIPPED`；只有 `PENDING_SHIPMENT` 能发货。

### 顾客端

| 方法 | 路径 | 权限 | 返回 |
|---|---|---|---|
| GET | `/api/activities` | 公开 | `ActivityView[]`（全部活动） |
| GET | `/api/activities/{id}` | 公开 | `ActivityView` |
| GET | `/api/lottery/{activityId}/prizes` | 公开 | `LotteryPrizePublicView[]` |
| POST | `/api/lottery/{activityId}/draw` | 登录，每天 1 次 | `LotteryDrawResponse` |
| GET | `/api/lottery/{activityId}/me` | 登录 | `LotteryMyRecordView`（今天） |
| GET | `/api/lottery/my-prizes` | 登录，`page` / `size` | `PageResponse<LotteryPrizeRecordView>` |
| PUT | `/api/lottery/claims/{claimId}/address` | 登录，仅本人 | `LotteryClaimView` |

`ActivityView` 顾客端字段：`id, type, typeLabel, name, description, primaryColor,
coverImage, status, statusLabel, startAt, endAt`；`endAt` 为 `null` 表示无限期。

- 活动中心展示全部活动；`statusLabel` 是管理端状态（进行中 / 已结束），
  前端按 `startAt / endAt` 再细分「未开始」。
- 活动与奖池匿名可看，抽奖和我的记录需登录。
- 旧 `/api/lottery/active`、`/api/admin/lottery/activities/**` 已删除。

`LotteryPrizePublicView`：`id, name, image, level, remainingStock`。不暴露 `weight`；
抽奖按后端权重加权，前端转盘等分扇区只做视觉。

`LotteryDrawResponse`：

```json
{
  "result": "WIN",
  "prizeId": 12,
  "prizeName": "满100减10券",
  "prizeType": "COUPON",
  "prizeCode": "LOT-12-3",
  "message": "恭喜中奖"
}
```

- 每人每活动**每天** 1 次基础机会；签到宝箱发放的额外次数可以继续抽（每次都落一条记录，
  `draw_no` 从 1 递增）。基础机会用完且没有额外次数时，重复调用返回当天最新一条记录，不会重复中奖。
- 多奖项按 `weight` 加权：小奖权重高、实物大奖权重低；只从还有库存的奖项中选。
- 全部抽空返回 `THANKS`，这次机会同样消耗。
- 中奖与谢谢参与都落 `lottery_draw_records`；`uk_activity_user_day_no`
  `(activity_id, user_id, draw_date, draw_no)` 兜底同一天同一顺位只一条，`uk_prize_code` 防止同一奖券码重复中出。
- 券类中奖自动发一张 `source=LOTTERY` 的用户券，可与领券中心领取的同款券并存；
  实物中奖生成领取单，用户在「我的奖品」填地址。
- `LotteryMyRecordView`：`{drawn, result, prizeId, prizeName, prizeType, prizeCode, drawnAt, extraChances}`；
  `drawn` 表示**今天**基础机会是否已用，记录取当天最新一条；`extraChances` 是额外次数余额
  （所有抽奖活动通用，签到宝箱发放），没抽过时也会返回。
- `LotteryPrizeRecordView`：`{id, activityId, activityName, prizeId, prizeName, prizeImage,
  prizeType, prizeCode, drawnAt, claim, userCouponId, couponStatus, couponValidTo}`。
- 填地址请求：`{receiverName, receiverPhone, receiverAddress}`；已发货后返回 400。

**并发保证**：Redis Set 按天做参与名单缓存与 `SPOP` 原子领奖；MySQL 唯一键是最终兜底；
额外次数用条件更新 `balance = balance - 1 WHERE balance >= 1` 原子扣减；
MySQL 写入 / 发奖失败时额外次数与奖券都退回，用户可以重试。

## 29. 签到与招财树宝箱（2026-11-30，V46）

### 顾客端（均需登录）

| 方法 | 路径 | 请求 | 返回 |
|---|---|---|---|
| GET | `/api/checkin` | — | `CheckinOverviewView` |
| POST | `/api/checkin/sign` | — | `CheckinOverviewView` |
| POST | `/api/checkin/chests/{chestId}/open` | — | `CheckinOverviewView` |

`CheckinOverviewView`：

```json
{
  "month": "2026-11",
  "signedDays": [1, 2, 3, 5],
  "signedToday": false,
  "todayEnergy": 20,
  "energy": 50,
  "chests": [
    {
      "id": 1,
      "level": 1,
      "energyThreshold": 50,
      "state": "CLAIMABLE",
      "stateLabel": "可开启",
      "rewards": [
        { "rewardType": "COUPON", "label": "签到满100减10券", "amount": 1 }
      ]
    }
  ]
}
```

- 能量：工作日签到 +10、周末 +20，按自然月累计，每月 1 号重置；
- `signedDays` 是本月已签到日期（1–31）；`todayEnergy` 是今天签到可得 / 已得的能量；
- 宝箱 `state`：`LOCKED` 未解锁 / `CLAIMABLE` 可开启 / `CLAIMED` 本月已领取；
  停用的宝箱不返回；`rewardType` 为 `COUPON` / `LOTTERY_CHANCE`；
- 签到重复调用返回 400「今天已经签到过了」；
- 开箱：能量不足返回 400「能量还不够，继续签到攒能量吧」，本月已领返回 400
  「本月已经领取过这个宝箱」；成功时奖励即时到账（券进「我的优惠券」，抽奖次数进抽奖页）。

### 管理端（ADMIN）

> RBAC 权限码（V46）：查看 `admin:checkin:view`，修改 `admin:checkin:manage`；
> 修改进审计 `CHECKIN_CHEST_UPDATE`。

| 方法 | 路径 | 请求 | 返回 |
|---|---|---|---|
| GET | `/api/admin/checkin/chests` | — | `CheckinChestAdminView[]` |
| PUT | `/api/admin/checkin/chests/{chestId}` | `CheckinChestUpdateRequest` | `CheckinChestAdminView` |

`CheckinChestAdminView`：`{id, level, energyThreshold, enabled,
rewards: [{id, rewardType, couponId, couponName, amount}]}`

`CheckinChestUpdateRequest`：`{energyThreshold, enabled, rewards: [{rewardType, couponId, amount}]}`

- 奖励组合整体替换（先删后插），一个宝箱最多 5 条；
- 券类奖励必须选**平台券**、数量固定 1 张，同一宝箱不能重复配置同一张券；
  抽奖机会 `amount` 1–99，所有抽奖活动通用、长期有效；
- 能量门槛必须大于 0；停用后顾客端不再展示该宝箱，已领取记录不受影响。

## 30. 数据报表导出（2026-11-30，M-report / V47）

管理端与商家端共用四类只读汇总报表；商家端数据范围由登录态强制为本店。

### 30.1 接口

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/admin/reports/{type}` | `admin:report:view` | 报表预览 |
| GET | `/api/admin/reports/{type}/export` | `admin:report:export` | 导出文件 |
| GET | `/api/merchant/reports/{type}` | 商家登录 | 本店报表预览 |
| GET | `/api/merchant/reports/{type}/export` | 商家登录 | 本店报表导出 |

`type` ∈ `sales-summary` / `product-sales` / `merchant-summary` / `after-sales-summary`；
`merchant-summary` 仅管理端，商家端访问返回 `code=403`。

**查询参数**

| 参数 | 必填 | 说明 |
|---|---|---|
| `dateFrom` / `dateTo` | 是 | `YYYY-MM-DD`，闭区间，跨度 1–366 天 |
| `merchantId` | 否 | 仅管理端；销售汇总 / 商品销售 / 售后汇总可用 |
| `groupBy` | 否 | 仅售后汇总：`day`（默认）/ `merchant`（仅管理端） |
| `format` | 否 | 导出格式：`csv`（默认）/ `xlsx` |

**预览响应** `Result<ReportView>`：

```json
{
  "code": 200,
  "data": {
    "type": "sales-summary",
    "title": "销售汇总",
    "headers": ["日期", "下单数", "支付订单数", "成交额", "退款额", "净成交额", "客单价"],
    "rows": [["2020-01-02", 1, 1, 88.00, 0.00, 88.00, 88.00]],
    "totalRows": 1,
    "truncated": false
  }
}
```

- `rows` 最多 200 行；`totalRows` 是实际查询行数（最多 5000）；
- `truncated=true` 表示已达到 5000 行导出上限；
- 金额是数字（BigDecimal），前端按两位小数展示。

**导出响应**：直接返回文件流（不套 `Result`）。

- CSV：`text/csv;charset=UTF-8`，带 UTF-8 BOM；
- Excel：`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`；
- `Content-Disposition: attachment; filename="{type}_{dateFrom}_{dateTo}.{ext}"`；
- 空数据也输出表头；单次最多 5000 行。

### 30.2 报表列与口径

**销售汇总（按日）**

`日期, 下单数, 支付订单数, 成交额, 退款额, 净成交额, 客单价`

- 下单数按 `created_at`，排除 `CREATING` / `CREATE_FAILED`；
- 支付订单数 / 成交额按 `paid_at`，状态 `PAID/SHIPPED/COMPLETED/REFUNDING/REFUNDED`；
- 退款额 = 售后单 `refunded_at` 当天的 `refund_amount` + 旧整单退款
  （`REFUNDED` 且 `refund_handled_at` 当天、无售后单）的 `refunded_amount`；
- 净成交额 = 成交额 − 退款额；客单价 = 成交额 ÷ 支付订单数（0 单为 0.00）；
- 区间内每天一行，无数据补 0。

**商品销售（按商品 / SKU）**

`店铺（仅平台）, 商品ID, 商品名, SKU ID, 规格, 销量, 销售额, 退款件数, 退款金额, 当前库存`

- 销量 / 销售额来自已支付订单的订单项快照（销售额为优惠前小计）；
- 退款件数 / 金额来自 `refunded_at` 在区间内、`REFUNDED` 的售后明细；
  旧整单退款没有订单项维度，不计入；
- 当前库存为查询时的 `product_skus.stock`；SKU 已删除为空；
- 按销售额降序。

**商户经营汇总（仅平台）**

`店铺ID, 店铺名, 店铺状态, 下单数, 支付订单数, 成交额, 退款额, 净成交额, 售后单数, 在售商品数`

- 以全部店铺为驱动（含非 ACTIVE），按成交额降序；
- 售后单数按 `after_sales.created_at`；在售商品数为当前快照。

**售后汇总（按日 / 店铺）**

按日：`日期, 售后单数, 申请金额, 已退款金额, 仅退款单数, 退货退款单数, 处理中单数, 已驳回单数, 已取消单数`

按店铺：`店铺ID, 店铺名, 售后单数, 申请金额, 已退款金额, 仅退款单数, 退货退款单数, 处理中单数, 已驳回单数, 已取消单数`

- 售后单按 `created_at` 归集；已退款金额取这批单中 `REFUNDED` 的 `refund_amount`；
- 处理中 = `PENDING_REVIEW / WAITING_RETURN / RETURN_SHIPPED`；
- 按日模式补零；按店铺模式只输出区间内有售后单的店铺。

