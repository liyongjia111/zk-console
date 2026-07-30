package com.zkconsole.testsupport;

import org.apache.curator.test.TestingServer;

import java.util.concurrent.CountDownLatch;

/**
 * 系统端到端测试专用的嵌入式 ZooKeeper 进程。
 */
public final class EmbeddedZooKeeperMain {

    private EmbeddedZooKeeperMain() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("用法: EmbeddedZooKeeperMain <port>");
        }
        int port = Integer.parseInt(args[0]);
        CountDownLatch shutdown = new CountDownLatch(1);
        try (TestingServer server = new TestingServer(port, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(shutdown::countDown));
            System.out.println("[INFO] 嵌入式 ZooKeeper 已启动: " + server.getConnectString());
            shutdown.await();
        }
    }
}
