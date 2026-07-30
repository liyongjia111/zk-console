package com.zkconsole.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 更新节点数据请求 DTO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UpdateDataRequest {

    /** 节点数据 */
    private String data;

    /** 数据编码：text 或 base64 */
    private String format;
}
