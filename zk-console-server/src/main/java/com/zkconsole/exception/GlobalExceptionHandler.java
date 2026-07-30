package com.zkconsole.exception;

import com.zkconsole.model.ApiResponse;
import org.apache.zookeeper.KeeperException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.NoSuchElementException;

/**
 * 全局异常处理器
 * 将 ZK 异常转换为合适的 HTTP 状态码和统一响应格式
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 连接丢失
     */
    @ExceptionHandler(KeeperException.ConnectionLossException.class)
    public ResponseEntity<ApiResponse<Void>> handleConnectionLoss(KeeperException.ConnectionLossException e) {
        log.warn("ZK 连接丢失: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error("ZooKeeper 连接丢失"));
    }

    /**
     * 会话过期
     */
    @ExceptionHandler(KeeperException.SessionExpiredException.class)
    public ResponseEntity<ApiResponse<Void>> handleSessionExpired(KeeperException.SessionExpiredException e) {
        log.warn("ZK 会话过期: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(ApiResponse.error("ZooKeeper 会话已过期"));
    }

    /**
     * 节点不存在
     */
    @ExceptionHandler(KeeperException.NoNodeException.class)
    public ResponseEntity<ApiResponse<Void>> handleNoNode(KeeperException.NoNodeException e) {
        log.warn("ZK 节点不存在: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error("节点不存在: " + e.getPath()));
    }

    /**
     * 节点已存在
     */
    @ExceptionHandler(KeeperException.NodeExistsException.class)
    public ResponseEntity<ApiResponse<Void>> handleNodeExists(KeeperException.NodeExistsException e) {
        log.warn("ZK 节点已存在: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("节点已存在: " + e.getPath()));
    }

    /**
     * 节点非空（有子节点）
     */
    @ExceptionHandler(KeeperException.NotEmptyException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotEmpty(KeeperException.NotEmptyException e) {
        log.warn("ZK 节点非空: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("节点非空，包含子节点: " + e.getPath()));
    }

    /**
     * 数据版本冲突
     */
    @ExceptionHandler(KeeperException.BadVersionException.class)
    public ResponseEntity<ApiResponse<Void>> handleBadVersion(KeeperException.BadVersionException e) {
        log.warn("ZK 数据版本冲突: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.error("数据版本冲突: " + e.getPath()));
    }

    /**
     * 其他 ZK 异常
     */
    @ExceptionHandler(KeeperException.class)
    public ResponseEntity<ApiResponse<Void>> handleKeeperException(KeeperException e) {
        log.error("ZK 操作异常: {}", e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("ZooKeeper 操作失败"));
    }

    /** 请求参数不合法 */
    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalArgument(IllegalArgumentException e) {
        log.warn("请求参数不合法: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(e.getMessage()));
    }

    /** 请求的连接不存在 */
    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ApiResponse<Void>> handleNotFound(NoSuchElementException e) {
        log.warn("资源不存在: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(ApiResponse.error(e.getMessage()));
    }

    /** 服务资源已达到安全上限 */
    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ApiResponse<Void>> handleIllegalState(IllegalStateException e) {
        log.warn("服务状态不允许当前操作: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(ApiResponse.error(e.getMessage()));
    }

    /**
     * 业务异常（如连接不存在）
     */
    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ApiResponse<Void>> handleRuntimeException(RuntimeException e) {
        log.error("运行时异常: {}", e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("请求处理失败"));
    }

    /**
     * 兜底异常
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleException(Exception e) {
        log.error("未知异常: {}", e.getMessage(), e);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error("服务器内部错误"));
    }
}
