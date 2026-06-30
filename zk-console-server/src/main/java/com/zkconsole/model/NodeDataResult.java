package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 节点数据结果
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NodeDataResult {

    /** 节点路径 */
    private String path;

    /** 节点数据（字符串或 Base64 编码） */
    private String data;

    /** 数据格式：text 或 base64 */
    private String format;

    /** 节点 Stat 信息 */
    private NodeStatVO stat;
}
