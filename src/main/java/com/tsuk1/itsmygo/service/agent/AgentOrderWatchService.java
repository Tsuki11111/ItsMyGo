package com.tsuk1.itsmygo.service.agent;

import com.tsuk1.itsmygo.common.order.OrderStatusChangedEvent;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentWatchView;
import com.tsuk1.itsmygo.pojo.entity.order.Order;

/**
 * 订单进展关注（M32）：建立关注、订单状态变更投递、定时扫描兜底。
 *
 * <p>关注复用 {@code agent_actions}（类型 {@code ORDER_WATCH}、状态 {@code PENDING}），
 * 不新增表；agent 只负责在自己的会话里写回访话术，订单事实和生命周期都在这里。</p>
 */
public interface AgentOrderWatchService {

    /** agent 显式要求关注；会话必须属于当前用户。 */
    AgentWatchView create(long userId, String sessionId, String orderNo, String event);

    /**
     * 催办成功后的自动关注：best-effort，返回是否真正建立了关注；
     * 失败不能反过来把已经发出的催办标成失败。
     */
    boolean createForUrge(long userId, String sessionId, Order order, String event);

    /** 订单状态提交后的投递入口。 */
    void onOrderStatusChanged(OrderStatusChangedEvent event);

    /** 定时兜底：过期、目标不可达、漏发、进程崩溃留下的 EXECUTING。 */
    void scan();
}
