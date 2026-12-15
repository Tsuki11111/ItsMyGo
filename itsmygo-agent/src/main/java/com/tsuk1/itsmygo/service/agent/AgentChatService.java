package com.tsuk1.itsmygo.service.agent;

import com.tsuk1.itsmygo.pojo.dto.agent.AgentConverseRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentHistoryView;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentSessionView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentStopRequest;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

public interface AgentChatService {

    SseEmitter converse(CurrentUser user, AgentConverseRequest request);

    boolean stop(CurrentUser user, AgentStopRequest request);

    AgentHistoryView history(CurrentUser user, String sessionId, int limit);

    List<AgentSessionView> sessions(CurrentUser user, int limit);

    /**
     * 删除会话：agent 侧清消息 / 归属 / 检查点，Java 侧清归属表并取消未确认动作。
     * 删除不可恢复；正在回复中的会话不允许删除。
     */
    void deleteSession(CurrentUser user, String sessionId);
}
