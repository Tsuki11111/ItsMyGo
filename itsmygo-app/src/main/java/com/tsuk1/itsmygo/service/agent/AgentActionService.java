package com.tsuk1.itsmygo.service.agent;

import com.tsuk1.itsmygo.pojo.vo.agent.AgentActionView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentOrderDraftRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentRefundDraftRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentUrgeRefundRequest;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentUrgeShipmentRequest;

import java.util.List;

/**
 * 客服智能体的写操作：先落「待确认动作」，用户确认后才真正调业务 Service。
 * agent 只能 prepare，不能 confirm —— 确认必须来自浏览器里的登录用户。
 */
public interface AgentActionService {

    AgentActionView prepareOrder(long userId, String sessionId, AgentOrderDraftRequest request);

    /** 修改待确认的下单草稿（地址/数量），复用 prepare 的校验与重新计价 */
    AgentActionView updateOrderDraft(long userId, String actionNo,
                                     AgentOrderDraftRequest request);

    /** 已取消/已过期的下单草稿重新生成一张待确认草稿（复用原快照） */
    AgentActionView reprepareOrder(long userId, String actionNo);

    AgentActionView prepareRefund(long userId, String sessionId, AgentRefundDraftRequest request);

    AgentActionView prepareUrgeShipment(long userId, String sessionId,
                                        AgentUrgeShipmentRequest request);

    AgentActionView prepareUrgeRefund(long userId, String sessionId,
                                      AgentUrgeRefundRequest request);

    /** agent 确认后调用：校验归属 / 状态 / 幂等，以 AGENT 身份发送商家站内消息。 */
    AgentActionView executeUrgeShipment(long userId, String sessionId, String actionNo);

    AgentActionView executeUrgeRefund(long userId, String sessionId, String actionNo);

    AgentActionView confirm(long userId, String actionNo);

    AgentActionView cancel(long userId, String actionNo);

    List<AgentActionView> list(long userId, String sessionId);
}
