package com.tsuk1.itsmygo.common.agent;

import agent.v1.Event;
import agent.v1.FormResult;
import agent.v1.HistoryMessage;
import agent.v1.SessionInfo;

import java.time.Duration;
import java.util.Iterator;
import java.util.List;

/**
 * 客服智能体 gRPC 网关。抽成接口便于 Controller/Service 测试时 mock，
 * 不依赖真实 8003 服务。
 */
public interface AgentGateway {

    boolean configured();

    /**
     * @param formResult     会话内表单回传；null 表示普通文本对话（老客户端）。
     * @param toolTicket     本轮工具调用票据（由 Java 签发，经 metadata 下发给 agent；
     *                       agent 回调 /internal/agent/** 时带回，见 AgentToolTicketService）
     * @param enableWebSearch 顾客的联网搜索偏好（客户设置，默认 true）
     * @param stream          顾客的流式输出偏好（客户设置，默认 false）；
     *                        true 时 agent 会额外推 {@code delta} 事件
     */
    Iterator<Event> converse(long userId, String sessionId, String message, FormResult formResult,
                             Duration deadline, String toolTicket,
                             boolean enableWebSearch, boolean stream);

    /**
     * Java 动作完成后的内部事件（不来自浏览器）。agent 侧不跑主模型，只执行对应完成图。
     *
     * @param event   例如 urge-shipment-confirmed
     * @param payload JSON 字符串（订单号、店铺名等）
     */
    Iterator<Event> internalEvent(long userId, String sessionId, String event,
                                  String payload, String toolTicket, Duration deadline);

    boolean stop(long userId, String sessionId, String runId);

    List<HistoryMessage> history(long userId, String sessionId, int limit);

    List<SessionInfo> sessions(long userId, int limit);

    /**
     * 删除会话在 agent 侧的全部数据（消息 / 归属 / 检查点）。
     * Java 侧先校验 {@code agent_sessions} 归属，agent 再按 x-user-id 校验一次。
     *
     * @return 是否删除了消息（幂等删除返回 false）
     */
    boolean deleteSession(long userId, String sessionId);
}
