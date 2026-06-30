package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 连接健康状态
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ConnectionHealth {
    /** Curator 状态名（CONNECTED/RECONNECTED/SUSPENDED/LOST/READ_ONLY） */
    private String state;
    /** 底层是否已连接 */
    private boolean alive;
}
