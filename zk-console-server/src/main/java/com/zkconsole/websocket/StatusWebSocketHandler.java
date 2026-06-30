package com.zkconsole.websocket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.zkconsole.model.ConnectionVO;
import com.zkconsole.service.ZkConnectionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 连接状态 WebSocket 处理器
 * 每 2 秒广播所有连接的状态变更
 */
@Component
@EnableScheduling
public class StatusWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(StatusWebSocketHandler.class);
    private final Set<WebSocketSession> sessions = new CopyOnWriteArraySet<>();
    private final ZkConnectionService connectionService;
    private final ObjectMapper objectMapper = new ObjectMapper();

    /** 上一次的状态快照（用于检测变更） */
    private Map<String, String> lastStates = new HashMap<>();

    public StatusWebSocketHandler(ZkConnectionService connectionService) {
        this.connectionService = connectionService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.add(session);
        log.info("WebSocket 连接建立: {}", session.getId());
        // 立即发送当前状态
        pushCurrentState(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        sessions.remove(session);
        log.info("WebSocket 连接关闭: {}", session.getId());
    }

    /** 定时广播状态（每 1 秒） */
    @Scheduled(fixedRate = 1000)
    public void broadcastStatus() {
        if (sessions.isEmpty()) return;

        List<ConnectionVO> connections = connectionService.listAll();
        Map<String, String> currentStates = new HashMap<>();
        boolean changed = false;

        for (ConnectionVO conn : connections) {
            String state = normalizeState(conn.getStatus());
            currentStates.put(conn.getConnectionId(), state);
            conn.setStatus(state); // 规范化后写回
            String last = lastStates.get(conn.getConnectionId());
            if (!state.equals(last)) {
                changed = true;
            }
        }

        // 检测是否有连接被移除
        if (currentStates.size() != lastStates.size()) {
            changed = true;
        }

        if (!changed) return;

        lastStates = currentStates;

        try {
            String json = objectMapper.writeValueAsString(connections);
            TextMessage message = new TextMessage(json);
            for (WebSocketSession session : sessions) {
                if (session.isOpen()) {
                    try {
                        session.sendMessage(message);
                    } catch (IOException e) {
                        log.warn("发送 WebSocket 消息失败: {}", e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.error("序列化连接状态失败", e);
        }
    }

    /** 标准化 Curator 状态为前端可用值 */
    private String normalizeState(String raw) {
        if (raw == null) return "disconnected";
        return switch (raw.toUpperCase()) {
            case "CONNECTED", "RECONNECTED", "READ_ONLY" -> "connected";
            case "SUSPENDED", "LOST" -> "error";
            default -> raw.toLowerCase();
        };
    }

    /** 向单个客户端推送当前状态 */
    private void pushCurrentState(WebSocketSession session) {
        try {
            List<ConnectionVO> connections = connectionService.listAll();
            String json = objectMapper.writeValueAsString(connections);
            session.sendMessage(new TextMessage(json));
        } catch (IOException e) {
            log.warn("推送初始状态失败: {}", e.getMessage());
        }
    }
}
