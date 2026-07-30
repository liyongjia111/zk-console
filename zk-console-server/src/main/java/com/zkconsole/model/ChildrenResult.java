package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 子节点列表结果
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ChildrenResult {

    /** 父节点路径 */
    private String path;

    /** 子节点列表（当前页） */
    private List<ZkNodeVO> nodes;

    /** 子节点总数（用于前端分页器） */
    private int total;

    /** 当前页起始偏移 */
    private int offset;

    /** 每页大小 */
    private int limit;

    /** 下一页名称游标；无后续数据时为 null */
    private String nextCursor;

    /** 是否仍有后续子节点 */
    private boolean hasMore;
}
