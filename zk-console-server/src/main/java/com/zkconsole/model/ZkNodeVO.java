package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * ZK 节点 VO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ZkNodeVO {

    /** 节点名称 */
    private String name;

    /** 节点完整路径 */
    private String path;

    /** 是否有子节点 */
    private boolean hasChildren;

    /** 节点 Stat 信息 */
    private NodeStatVO stat;
}
