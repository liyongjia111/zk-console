package com.zkconsole.perftest;

import org.apache.curator.framework.CuratorFramework;
import org.apache.curator.framework.CuratorFrameworkFactory;
import org.apache.curator.retry.ExponentialBackoffRetry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ZK Console 海量测试数据生成器
 *
 * 使用 Curator 批量创建 ZK 节点，支持:
 * - 宽层测试: 单层最多 100,000 节点
 * - 深层测试: 最多 20 层深度
 * - 综合场景: 5 层，宽度梯度递增
 *
 * 编译: mvn compile (在 zk-console-server 目录下)
 * 运行: java -cp "target/classes:$(mvn dependency:build-classpath -q -DincludeScope=runtime -Dmdep.outputFile=/dev/stdout)" \
 *          com.zkconsole.perftest.DataGenerator [mode] [args...]
 */
public class DataGenerator {

    private static final String ZK_HOST = System.getProperty("zk.host", "localhost:2181");
    private static final String ROOT = "/perf-test";
    private static final int BATCH_SIZE = 500;
    private static final int THREADS = 10;
    private static final byte[] DATA = "perf-test-data".getBytes();

    private final CuratorFramework curator;
    private final AtomicLong createdCount = new AtomicLong(0);
    private final AtomicInteger errorCount = new AtomicInteger(0);
    private final long startTime;

    public DataGenerator() {
        this.curator = CuratorFrameworkFactory.builder()
                .connectString(ZK_HOST)
                .sessionTimeoutMs(60000)
                .connectionTimeoutMs(15000)
                .retryPolicy(new ExponentialBackoffRetry(1000, 3))
                .build();
        this.startTime = System.currentTimeMillis();
    }

    // ============================================================
    // 主入口
    // ============================================================

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            printUsage();
            System.exit(1);
        }

        DataGenerator gen = new DataGenerator();
        gen.start();

        try {
            // 清理旧数据
            System.out.println("[INFO] 清理旧测试数据...");
            try { gen.curator.delete().deletingChildrenIfNeeded().forPath(ROOT); }
            catch (Exception ignored) {}
            Thread.sleep(500);

            // 创建根节点
            gen.curator.create().creatingParentsIfNeeded().forPath(ROOT, "perf-test-root".getBytes());

            String mode = args[0];
            switch (mode) {
                case "wide" -> {
                    int count = args.length > 1 ? Integer.parseInt(args[1]) : 1000;
                    System.out.printf("[INFO] ===== 宽层测试: /perf-test/wide/%d 个子节点 =====%n", count);
                    gen.generateWide(ROOT + "/wide", count);
                }
                case "deep" -> {
                    int depth = args.length > 1 ? Integer.parseInt(args[1]) : 20;
                    int width = args.length > 2 ? Integer.parseInt(args[2]) : 10;
                    System.out.printf("[INFO] ===== 深层测试: %d 层, 每层 %d 节点 =====%n", depth, width);
                    gen.generateDeep(ROOT + "/deep", depth, width);
                }
                case "combined" -> {
                    System.out.println("[INFO] ===== 综合场景 =====");
                    gen.generateCombined(ROOT + "/combined");
                }
                case "full" -> {
                    System.out.println("[INFO] ===== 全量测试 =====");
                    gen.generateWide(ROOT + "/wide-10k", 10000);
                    gen.generateWide(ROOT + "/wide-50k", 50000);
                    gen.generateWide(ROOT + "/wide-100k", 100000);
                    gen.generateDeep(ROOT + "/deep", 20, 10);
                }
                default -> {
                    printUsage();
                    System.exit(1);
                }
            }

            gen.printStats();
        } finally {
            gen.close();
        }
    }

    // ============================================================
    // 生成逻辑
    // ============================================================

    /** 宽层生成: 在指定路径下创建 count 个子节点 */
    void generateWide(String parentPath, int count) throws Exception {
        // 确保父节点存在
        curator.create().creatingParentsIfNeeded().forPath(parentPath, DATA);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> futures = new ArrayList<>();

        int batches = (count + BATCH_SIZE - 1) / BATCH_SIZE;
        for (int b = 0; b < batches; b++) {
            final int start = b * BATCH_SIZE + 1;
            final int end = Math.min((b + 1) * BATCH_SIZE, count);
            final String parent = parentPath;

            futures.add(pool.submit(() -> {
                for (int i = start; i <= end; i++) {
                    try {
                        String nodeName = String.format("node-%06d", i);
                        curator.create()
                                .creatingParentsIfNeeded()
                                .forPath(parent + "/" + nodeName, DATA);
                        long total = createdCount.incrementAndGet();
                        if (total % 5000 == 0) {
                            System.out.printf("  [进度] 已创建 %,d / %,d 节点 (%.1f%%)%n",
                                    total, count, total * 100.0 / count);
                        }
                    } catch (Exception e) {
                        errorCount.incrementAndGet();
                        if (errorCount.get() <= 5) {
                            System.err.println("  [ERROR] 创建节点失败: " + e.getMessage());
                        }
                    }
                }
            }));
        }

        // 等待完成
        for (Future<?> f : futures) {
            try { f.get(300, TimeUnit.SECONDS); }
            catch (TimeoutException e) { System.err.println("[WARN] 批次超时"); }
        }
        pool.shutdown();
    }

    /** 深层生成: depth 层，每层 width 个子节点 */
    void generateDeep(String rootPath, int depth, int width) throws Exception {
        curator.create().creatingParentsIfNeeded().forPath(rootPath, DATA);
        createdCount.incrementAndGet();

        String current = rootPath;
        for (int d = 1; d <= depth; d++) {
            String levelPath = current + String.format("/level-%02d", d);
            curator.create().creatingParentsIfNeeded().forPath(levelPath, DATA);
            createdCount.incrementAndGet();

            // 在该层创建 width 个叶子节点
            for (int w = 1; w <= width; w++) {
                String nodePath = levelPath + String.format("/node-%03d", w);
                curator.create().creatingParentsIfNeeded().forPath(nodePath, DATA);
                createdCount.incrementAndGet();
            }

            System.out.printf("  [进度] 第 %d/%d 层完成%n", d, depth);
            current = levelPath;
        }
    }

    /** 综合场景: 3 层，宽度 10 → 100 → 1000 */
    void generateCombined(String rootPath) throws Exception {
        curator.create().creatingParentsIfNeeded().forPath(rootPath, DATA);
        createdCount.incrementAndGet();

        // 第 1 层: 10 个服务
        for (int s = 1; s <= 10; s++) {
            String svcPath = rootPath + String.format("/service-%02d", s);
            curator.create().creatingParentsIfNeeded().forPath(svcPath, DATA);
            createdCount.incrementAndGet();

            // 第 2 层: 每个服务 100 个实例
            for (int i = 1; i <= 100; i++) {
                String instPath = svcPath + String.format("/instance-%03d", i);
                curator.create().creatingParentsIfNeeded().forPath(instPath, DATA);
                createdCount.incrementAndGet();

                // 第 3 层: 每个实例 1000 个端点
                for (int e = 1; e <= 1000; e++) {
                    String epPath = instPath + String.format("/endpoint-%04d", e);
                    curator.create().creatingParentsIfNeeded().forPath(epPath, DATA);
                    long total = createdCount.incrementAndGet();
                    if (total % 5000 == 0) {
                        System.out.printf("  [进度] 已创建 %,d 节点%n", total);
                    }
                }
                System.out.printf("  [进度] service-%02d/instance-%03d 完成%n", s, i);
            }
        }
    }

    // ============================================================
    // 工具方法
    // ============================================================

    void start() {
        curator.start();
        try {
            if (!curator.blockUntilConnected(15, TimeUnit.SECONDS)) {
                throw new RuntimeException("连接 ZK 超时: " + ZK_HOST);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
        System.out.println("[INFO] 已连接 ZK: " + ZK_HOST);
    }

    void close() {
        curator.close();
    }

    void printStats() {
        long elapsed = (System.currentTimeMillis() - startTime) / 1000;
        System.out.println();
        System.out.println("========================================");
        System.out.printf("  数据生成完成!%n");
        System.out.printf("  总节点数: %,d%n", createdCount.get());
        System.out.printf("  失败数:   %,d%n", errorCount.get());
        System.out.printf("  总耗时:   %ds (%.1f 分钟)%n", elapsed, elapsed / 60.0);
        System.out.printf("  速率:     %,d 节点/秒%n",
                elapsed > 0 ? createdCount.get() / elapsed : createdCount.get());
        System.out.println("========================================");
    }

    static void printUsage() {
        System.out.println("用法: java DataGenerator <mode> [args...]");
        System.out.println();
        System.out.println("模式:");
        System.out.println("  wide <count>     宽层测试, 如: wide 100000");
        System.out.println("  deep <depth> <width>  深层测试, 如: deep 20 10");
        System.out.println("  combined         综合场景 (10→100→1000)");
        System.out.println("  full             全量测试 (10K+50K+100K+20deep)");
        System.out.println();
        System.out.println("JVM 参数建议:");
        System.out.println("  -Dzk.host=localhost:2181  指定 ZK 地址");
        System.out.println("  -Xmx2g                    大内存 (100K 节点需要)");
    }
}
