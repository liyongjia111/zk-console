package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 创建节点请求 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class CreateNodeRequest {

    /** 节点名称 */
    private String name;

    /** 节点数据 */
    private String data;

    /** 节点模式：PERSISTENT 或 EPHEMERAL */
    private String mode;
}
