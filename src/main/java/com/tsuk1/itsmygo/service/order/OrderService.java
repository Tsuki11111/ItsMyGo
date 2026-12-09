package com.tsuk1.itsmygo.service.order;

import com.tsuk1.itsmygo.pojo.vo.order.CheckoutView;
import com.tsuk1.itsmygo.pojo.dto.order.CreateOrderRequest;
import com.tsuk1.itsmygo.pojo.vo.order.LogisticsView;
import com.tsuk1.itsmygo.pojo.vo.order.OrderView;
import com.tsuk1.itsmygo.pojo.dto.common.PageResponse;
import com.tsuk1.itsmygo.pojo.dto.order.ShipRequest;
import com.tsuk1.itsmygo.pojo.entity.order.Order;

import java.time.LocalDate;
import java.util.List;

public interface OrderService {

    /**
     * 领取一次性提交令牌 —— 进入结算页时调用，下单时带上。
     * 这是**防重复提交**的核心：用户连点两次「下单」只会成功一次。
     */
    String issueToken(Long userId);

    /** 结算下单：按商户拆成多个子订单，各自支付/发货/退款 */
    CheckoutView create(Long userId, CreateOrderRequest request);

    /**
     * 顾客端订单列表（**带明细**）。
     *
     * @param previewLimit 每个订单最多返回几条明细；≤0 表示不截断。
     *                     列表页传 3 就够（卡片上只显示前几件 + 「共 N 件」），
     *                     避免把几十条明细全传过去
     */
    /** 不带状态过滤的旧签名，保留给测试与内部调用 */
    default PageResponse<OrderView> pageForCustomer(Long userId, int page, int size, int previewLimit) {
        return pageForCustomer(userId, page, size, previewLimit, null, null);
    }

    /**
     * @param status 逗号分隔的订单状态名（如 {@code "PAID,SHIPPED"}）；空表示全部
     */
    default PageResponse<OrderView> pageForCustomer(Long userId, int page, int size, int previewLimit,
                                                    String status) {
        return pageForCustomer(userId, page, size, previewLimit, status, null);
    }

    /**
     * @param status 逗号分隔的订单状态名（如 {@code "PAID,SHIPPED"}）；空表示全部
     * @param scope  列表范围：{@code "after-sale"} 表示顾客端「退款/售后」标签
     *               （订单状态 {@code REFUNDING/REFUNDED} 或存在有效售后单），此时忽略 status
     */
    PageResponse<OrderView> pageForCustomer(Long userId, int page, int size, int previewLimit,
                                            String status, String scope);

    OrderView detailForCustomer(Long userId, Long orderId);

    /** 订单物流；未发货时返回 null */
    LogisticsView logisticsForCustomer(Long userId, Long orderId);

    /**
     * agent 工具查询：按订单号或最近订单，**只返回当前用户自己的**。
     * 订单号不属于该用户时返回空列表 —— 不泄露订单是否存在。
     */
    List<OrderView> findForAgent(Long userId, String orderNo, String status, int limit);

    /**
     * agent 工具查询（D60）：多了 {@code keyword}，按订单项商品名在自己的订单里模糊匹配。
     * 与订单号同时传时订单号优先（精确单号不需要再筛商品名）。
     */
    List<OrderView> findForAgent(Long userId, String orderNo, String status, String keyword, int limit);

    /** 模拟支付 */
    OrderView pay(Long userId, Long orderId);

    /** 取消订单（会回滚库存） */
    OrderView cancel(Long userId, Long orderId);

    OrderView confirmReceipt(Long userId, Long orderId);

    /**
     * 发货前（仅 PAID）修改订单收货地址：复制所选地址的快照到订单，
     * 并给商家发一条 SYSTEM 消息同步新地址；已发货/已关闭拒绝。
     */
    OrderView updateShippingAddress(Long userId, Long orderId, Long addressId);

    /** 申请退款：待发货 / 待收货 / 已完成 的订单可申请 */
    OrderView applyRefund(Long userId, Long orderId);

    /** 带退款原因；原因为空时按未填写处理 */
    OrderView applyRefund(Long userId, Long orderId, String reason);

    // ── 管理端 ──

    /** 旧签名兼容 */
    default PageResponse<Order> pageForAdmin(int page, int size, String status) {
        return pageForAdmin(page, size, status, null);
    }

    /** 平台可按商户筛选 */
    default PageResponse<Order> pageForAdmin(int page, int size, String status, Long merchantId) {
        return pageForAdmin(page, size, status, merchantId, null, null, null);
    }

    /** 管理端订单列表：状态 / 商户 / 关键词（订单号/收货人/电话/运单号）/ 下单日期范围 */
    PageResponse<Order> pageForAdmin(int page, int size, String status, Long merchantId,
                                     String keyword, LocalDate dateFrom, LocalDate dateTo);

    /** 导出用，最多 5000 条；筛选口径与 pageForAdmin 一致 */
    List<Order> listForAdminExport(String status, Long merchantId, String keyword,
                                   LocalDate dateFrom, LocalDate dateTo);

    OrderView detailForAdmin(Long orderId);

    OrderView ship(Long orderId, ShipRequest request);

    /** 同意退款：状态转已退款、回滚库存、支付流水置为已退款 */
    OrderView approveRefund(Long orderId);

    /** 驳回退款：回到申请前的状态，库存不动 */
    OrderView rejectRefund(Long orderId);

    // ── 商家端 ──

    PageResponse<Order> pageForMerchant(Long merchantId, int page, int size, String status);

    OrderView detailForMerchant(Long merchantId, Long orderId);

    OrderView shipForMerchant(Long merchantId, Long orderId, ShipRequest request);

    OrderView approveRefundForMerchant(Long merchantId, Long orderId);

    OrderView rejectRefundForMerchant(Long merchantId, Long orderId);

    /**
     * 取消超时未支付的订单并回滚库存。
     * @param minutes 超过多少分钟算超时；≤0 用默认值
     * @return 实际取消的订单数
     */
    int cancelExpired(int minutes);

    /**
     * 若该订单仍未支付且已超过 {@code minutes} 分钟，则取消并回滚库存 / 退券。
     * 用于 MQ 单条消息消费，幂等：已支付、已取消或未到时间都返回 false。
     */
    boolean cancelIfExpired(Long orderId, int minutes);
}
