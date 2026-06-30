package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 最近访问节点
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RecentNode {
    private String name;
    private String path;
}
