package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 连接配置（持久化用）
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConnectionConfig {
    /** ZK 地址 */
    private String address;
    /** ZK 端口 */
    private int port;
    /** 连接别名 */
    private String name;
}
