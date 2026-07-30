package com.zkconsole.service;

import org.junit.jupiter.api.Test;

import java.util.NoSuchElementException;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ZkConnectionServiceTest {

    private final ZkConnectionService service =
            new ZkConnectionService(60_000, 15_000, 20);

    @Test
    void 非法连接参数应在创建网络资源前拒绝() {
        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.connect("", 2181, "empty", null, null)
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.connect("127.0.0.1", 0, "port", null, null)
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.connect("127.0.0.1", 2181, "timeout", 999, null)
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> service.connect("host1,host2", 2181, "ensemble", null, null)
                )
        );
    }

    @Test
    void 非法默认配置和连接上限应在启动时拒绝() {
        assertAll(
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new ZkConnectionService(1_000, 15_000, 20)
                ),
                () -> assertThrows(
                        IllegalArgumentException.class,
                        () -> new ZkConnectionService(60_000, 15_000, 0)
                )
        );
    }

    @Test
    void 不存在的连接应返回明确的资源不存在异常() {
        assertThrows(
                NoSuchElementException.class,
                () -> service.getConnection("missing")
        );
    }
}
