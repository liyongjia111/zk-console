package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * ZooKeeper 节点 Stat 信息 VO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class NodeStatVO {

    /** 创建节点时的事务 ID */
    private long czxid;

    /** 最后修改节点时的事务 ID */
    private long mzxid;

    /** 创建时间 (ISO 格式字符串) */
    private String ctime;

    /** 最后修改时间 (ISO 格式字符串) */
    private String mtime;

    /** 数据版本号 */
    private int version;

    /** 子节点版本号 */
    private int cversion;

    /** ACL 版本号 */
    private int aversion;

    /** 如果是临时节点，则为 sessionId；否则为 0 */
    private long ephemeralOwner;

    /** 数据长度 */
    private int dataLength;

    /** 子节点数量 */
    private int numChildren;

    /** 最后修改子节点的事务 ID */
    private long pzxid;
}
