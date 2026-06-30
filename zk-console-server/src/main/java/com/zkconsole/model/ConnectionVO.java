package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 连接信息 VO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConnectionVO {

    /** 连接唯一标识 (UUID) */
    private String connectionId;

    /** ZooKeeper 地址 */
    private String address;

    /** ZooKeeper 端口 */
    private int port;

    /** 连接别名 */
    private String name;

    /** 连接状态 */
    private String status;

    /** 连接时间 (ISO 格式) */
    private String connectedAt;
}
