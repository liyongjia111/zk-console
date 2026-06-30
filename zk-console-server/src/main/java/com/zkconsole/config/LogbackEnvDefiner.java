package com.zkconsole.config;

import ch.qos.logback.core.PropertyDefinerBase;

/**
 * Logback 环境信息定义器
 */
public class LogbackEnvDefiner extends PropertyDefinerBase {
    @Override
    public String getPropertyValue() {
        return "zk-console";
    }
}
