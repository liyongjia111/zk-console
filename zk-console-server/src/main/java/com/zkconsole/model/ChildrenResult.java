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

    /** 子节点列表 */
    private List<ZkNodeVO> nodes;
}
