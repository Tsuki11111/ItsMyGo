# 核心业务流程图索引

这组图按「一个核心业务域一张图」组织，画的是**代码里真实存在的链路**（类名、Redis key、CAS 顺序、事务边界都按实现核对过），不是概念示意图。

- **SVG**：矢量版，随仓库提交，适合在线阅读与打印；**PNG**：2 倍像素导出，适合直接贴进文档 / 汇报。
- 统一读法：横向是泳道（浏览器 / API / Service / Redis / MySQL / MQ 等），箭头方向就是调用或数据流动方向；虚线表示异步、旁路或跨图引用。
- 图下方的状态机 / 图例块说明该业务域的状态取值或符号约定。

## 图清单

| # | 图 | 业务域 | 一句话说明 |
|---|---|---|---|
| 1 | [auth-flow](auth-flow.svg) | 认证与用户 | 注册 / 密码登录 / 短信验证码登录、JWT 签发与鉴权、按库实时推导角色（RBAC） |
| 2 | [product-flow](product-flow.svg) | 商品浏览与商品社区 | 商品列表 / 详情（布隆过滤器 + 互斥锁回源 + Redis 实时库存）、评价 / 问答 / 收藏 / 足迹 |
| 3 | [cart-flow](cart-flow.svg) | 购物车与结算 | 跨店购物车增删改、角标缓存（写库后事务提交再失效）、结算预览与按商户拆单 |
| 4 | [order-service-flow](order-service-flow.svg) | 订单服务 | 下单令牌 → 拆单 → 预扣 → 占位单 → 异步补账 → 支付 → 履约 → 取消 / 超时 → 售后入口 + 订单状态机 |
| 5 | [aftersale-flow](aftersale-flow.svg) | 售后 | 申请 → 商家 / 平台审核 → 寄回 → 退款执行，含撤销、超时自动处理、库存 / 券补偿 |
| 6 | [marketing-flow](marketing-flow.svg) | 营销玩法 | 优惠券领取与核销、签到 Bitmap 与宝箱、抽奖奖券码原子弹出与幂等发奖 |
| 7 | [merchant-flow](merchant-flow.svg) | 商家入驻与经营 | 入驻审核（PENDING → ACTIVE / REJECTED）、角色升级、商家后台商品 / 订单 / 售后 / 券、越权归属校验 |
| 8 | [notification-flow](notification-flow.svg) | 站内通知与订单回访 | 三端通知（bizKey 幂等）、订单状态事件 AFTER_COMMIT 投递、线程池回访 |
| 9 | [admin-flow](admin-flow.svg) | 平台治理与报表 | 数据概览、商家 / 商品 / 交易 / 售后治理、四类报表导出（CSV / Excel）、AOP 操作审计 |
| 10 | [agent-flow](agent-flow.svg) | AI 客服「买小购」 | 浏览器 SSE ↔ Java ↔ gRPC ↔ rag_helper，短期票据回调 `/internal/agent/**` |

## 推荐阅读顺序

按一次完整购物旅程串起来读，最省力：

1. **auth-flow** —— 用户先有身份
2. **product-flow** —— 逛商品、看评价
3. **cart-flow** —— 加购、结算
4. **order-service-flow** —— 下单、支付、履约（本组最核心的一张）
5. **aftersale-flow** —— 收货之后出问题怎么办
6. **marketing-flow** —— 穿插在整个旅程里的券 / 签到 / 抽奖
7. **merchant-flow** —— 商家侧看到的同一批数据
8. **notification-flow** —— 平台在各个节点给三端发的通知
9. **admin-flow** —— 平台侧的治理与报表
10. **agent-flow** —— 任意页面右下角的 AI 客服

## 与文档的对应关系

- 机制实现细节：[docs/implementation.md](../implementation.md)
- 选型：[docs/architecture.md](../architecture.md)；决策记录 D1–D63：[docs/decisions.md](../decisions.md)
- 接口契约：[docs/api.md](../api.md) 与 Apifox 项目 `9087916`
- 当前状态与待办：[HANDOFF.md](../../HANDOFF.md)
