package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 连接请求 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConnectRequest {

    /** ZooKeeper 地址 */
    private String address;

    /** ZooKeeper 端口 */
    private int port;

    /** 连接别名（可选） */
    private String name;

    /** 连接超时 (ms)，默认 15000 */
    private Integer connectionTimeoutMs;

    /** 会话超时 (ms)，默认 60000 */
    private Integer sessionTimeoutMs;
}
