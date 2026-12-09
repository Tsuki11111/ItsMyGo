package com.tsuk1.itsmygo.controller.agent;

import com.tsuk1.itsmygo.common.Result;
import com.tsuk1.itsmygo.common.ratelimit.RateLimit;
import com.tsuk1.itsmygo.pojo.vo.agent.AgentActionView;
import com.tsuk1.itsmygo.pojo.dto.agent.AgentOrderDraftRequest;
import com.tsuk1.itsmygo.common.identity.CurrentUser;
import com.tsuk1.itsmygo.service.agent.AgentActionService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 浏览器侧的确认接口。**只有登录用户能确认**，agent 只能 prepare。
 *
 * <p>确认接口只收 actionNo，业务参数全部来自服务端快照 ——
 * 用户看到什么就执行什么，客户端无法在确认时偷改数量 / 地址 / 金额。
 */
@RestController
@RequestMapping("/api/agent/actions")
public class AgentActionController {

    private final AgentActionService actionService;

    public AgentActionController(AgentActionService actionService) {
        this.actionService = actionService;
    }

    @GetMapping
    public Result<List<AgentActionView>> list(@AuthenticationPrincipal CurrentUser user,
                                              @RequestParam(required = false) String sessionId) {
        return Result.ok(actionService.list(user.id(), sessionId));
    }

    @RateLimit(scene = "agent-action", limit = 10, windowSeconds = 60, byUser = true)
    @PostMapping("/{actionNo}/confirm")
    public Result<AgentActionView> confirm(@AuthenticationPrincipal CurrentUser user,
                                           @PathVariable String actionNo) {
        return Result.ok(actionService.confirm(user.id(), actionNo));
    }

    /** 待确认下单草稿可改地址/数量；确认接口已经固定快照，确认后不能再改 */
    @RateLimit(scene = "agent-action", limit = 20, windowSeconds = 60, byUser = true)
    @PutMapping("/{actionNo}/order-draft")
    public Result<AgentActionView> updateOrderDraft(@AuthenticationPrincipal CurrentUser user,
                                                    @PathVariable String actionNo,
                                                    @RequestBody AgentOrderDraftRequest request) {
        return Result.ok(actionService.updateOrderDraft(user.id(), actionNo, request));
    }

    /** 已取消/已过期的下单草稿一键重新生成待确认卡片 */
    @RateLimit(scene = "agent-action", limit = 10, windowSeconds = 60, byUser = true)
    @PostMapping("/{actionNo}/reprepare")
    public Result<AgentActionView> reprepareOrder(@AuthenticationPrincipal CurrentUser user,
                                                  @PathVariable String actionNo) {
        return Result.ok(actionService.reprepareOrder(user.id(), actionNo));
    }

    @RateLimit(scene = "agent-action", limit = 10, windowSeconds = 60, byUser = true)
    @PostMapping("/{actionNo}/cancel")
    public Result<AgentActionView> cancel(@AuthenticationPrincipal CurrentUser user,
                                          @PathVariable String actionNo) {
        return Result.ok(actionService.cancel(user.id(), actionNo));
    }
}
