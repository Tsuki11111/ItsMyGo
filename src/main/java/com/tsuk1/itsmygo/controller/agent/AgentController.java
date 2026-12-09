package com.tsuk1.itsmygo.controller.agent;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.ratelimit.RateLimit;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentConverseRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentHistoryView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentPreferenceRequest;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentPreferenceView;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentSessionView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentStopRequest;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.service.agent.AgentChatService;
import com.tsuk1.itsmygo.service.agent.AgentPreferenceService;
import com.tsuk1.itsmygo.service.agent.AgentSessionEventService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * 买小购客服：浏览器用 fetch POST 建立 SSE 流（POST 可以带 Authorization），
 * 每次 Converse 的事件流只属于这次调用，不需要全局 SSE 连接和票据。
 */
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final AgentChatService agentChatService;
    private final AgentPreferenceService preferenceService;
    private final AgentSessionEventService sessionEventService;

    public AgentController(AgentChatService agentChatService,
                           AgentPreferenceService preferenceService,
                           AgentSessionEventService sessionEventService) {
        this.agentChatService = agentChatService;
        this.preferenceService = preferenceService;
        this.sessionEventService = sessionEventService;
    }

    /**
     * 会话事件订阅（D61）：回访等后台写入会话后，推一个「会话有更新」信号，
     * 前端收到即刷新当前会话。用 fetch 建立长连接（可带 Authorization），
     * 与对话流一样只属于当前用户；只推信号，不推消息内容。
     */
    @GetMapping(value = "/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@AuthenticationPrincipal CurrentUser user,
                             HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return sessionEventService.subscribe(user.id());
    }

    @RateLimit(scene = "agent-converse", limit = 10, windowSeconds = 60, byUser = true)
    @PostMapping(value = "/converse", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter converse(@AuthenticationPrincipal CurrentUser user,
                               @Valid @RequestBody AgentConverseRequest request,
                               HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-cache");
        response.setHeader("X-Accel-Buffering", "no");
        return agentChatService.converse(user, request);
    }

    @PostMapping("/stop")
    public Result<Boolean> stop(@AuthenticationPrincipal CurrentUser user,
                                @Valid @RequestBody AgentStopRequest request) {
        return Result.ok(agentChatService.stop(user, request));
    }

    @GetMapping("/history")
    public Result<AgentHistoryView> history(@AuthenticationPrincipal CurrentUser user,
                                            @RequestParam String sessionId,
                                            @RequestParam(defaultValue = "20") int limit) {
        return Result.ok(agentChatService.history(user, sessionId, limit));
    }

    /** 客服设置：没保存过时返回默认值（联网开 / 流式关）。 */
    @GetMapping("/preferences")
    public Result<AgentPreferenceView> preferences(@AuthenticationPrincipal CurrentUser user) {
        return Result.ok(preferenceService.get(user.id()));
    }

    /** 客服设置：两个开关全量覆盖（PUT 语义，缺字段 400）。 */
    @PutMapping("/preferences")
    public Result<AgentPreferenceView> savePreferences(@AuthenticationPrincipal CurrentUser user,
                                                       @Valid @RequestBody AgentPreferenceRequest request) {
        return Result.ok(preferenceService.save(user.id(), request));
    }

    /** 当前用户的历史会话（跨设备可用）；agent 与 Java 双侧都会按用户过滤。 */
    @GetMapping("/sessions")
    public Result<List<AgentSessionView>> sessions(@AuthenticationPrincipal CurrentUser user,
                                                   @RequestParam(defaultValue = "20") int limit) {
        return Result.ok(agentChatService.sessions(user, limit));
    }

    /**
     * 删除一个会话（不可恢复）：agent 侧清消息 / 归属 / 检查点，Java 侧清归属并取消未确认动作。
     * 正在回复中的会话返回 429；不是当前用户的会话返回 404。
     */
    @DeleteMapping("/sessions/{sessionId}")
    public Result<Boolean> deleteSession(@AuthenticationPrincipal CurrentUser user,
                                         @PathVariable String sessionId) {
        agentChatService.deleteSession(user, sessionId);
        return Result.ok(true);
    }
}
