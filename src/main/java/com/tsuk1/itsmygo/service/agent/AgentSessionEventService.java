package com.tsuk1.itsmygo.service.agent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * AI 会话的轻量实时通知（D61）：回访消息写入后，告诉浏览器「这个会话有新消息」。
 *
 * <p>只推「有更新」信号，不推消息内容 —— 内容仍由会话历史接口从 Mongo 读，
 * 避免两处维护、也避免把 PII 塞进推送。前端收到后刷新当前会话即可。</p>
 *
 * <p>单实例内存注册表；多实例部署需要 Redis Pub/Sub 或 MQ 广播（见 HANDOFF）。</p>
 */
@Slf4j
@Service
public class AgentSessionEventService {

    /** SSE 连接最长保持 30 分钟；超时后前端会自动重连 */
    private static final long EMITTER_TIMEOUT_MS = 30 * 60 * 1000L;

    private final Map<Long, List<SseEmitter>> emitters = new ConcurrentHashMap<>();

    /** 浏览器打开会话页时订阅；同一用户多标签会有多条连接，各自收到同一事件 */
    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(EMITTER_TIMEOUT_MS);
        emitters.computeIfAbsent(userId, key -> new CopyOnWriteArrayList<>()).add(emitter);
        // 连接完成 / 超时 / 出错时移除，避免向已关闭的流写数据
        emitter.onCompletion(() -> remove(userId, emitter));
        emitter.onTimeout(() -> remove(userId, emitter));
        emitter.onError(error -> remove(userId, emitter));
        try {
            emitter.send(SseEmitter.event().name("connected").data("ok"));
        } catch (IOException e) {
            remove(userId, emitter);
        }
        return emitter;
    }

    /** 回访消息写入后调用：只通知该用户，不携带消息内容 */
    public void notifySessionUpdated(Long userId, String sessionId) {
        List<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null || userEmitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : userEmitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("session-updated")
                        .data(Map.of("sessionId", sessionId == null ? "" : sessionId)));
            } catch (IOException e) {
                // 浏览器已断开：移除即可，重连后前端会拉一次历史兜底
                remove(userId, emitter);
            }
        }
    }

    /** 心跳：防止代理 / 浏览器把空闲连接当成断开 */
    @Scheduled(fixedDelay = 30_000)
    public void heartbeat() {
        for (Map.Entry<Long, List<SseEmitter>> entry : emitters.entrySet()) {
            for (SseEmitter emitter : entry.getValue()) {
                try {
                    emitter.send(SseEmitter.event().comment("ping"));
                } catch (IOException e) {
                    remove(entry.getKey(), emitter);
                }
            }
        }
    }

    private void remove(Long userId, SseEmitter emitter) {
        List<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null) {
            return;
        }
        userEmitters.remove(emitter);
        if (userEmitters.isEmpty()) {
            emitters.remove(userId);
        }
    }
}
