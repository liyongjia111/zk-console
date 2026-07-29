#!/bin/bash
# ZooKeeper 管控台启动脚本
# 用法: ./start.sh [--server.port=2188] [其他 Spring Boot 参数]

DIR="$(cd "$(dirname "$0")" && pwd)"
JAR=$(ls "$DIR"/zk-console-server-*.jar 2>/dev/null | head -1)

if [ -f "$DIR/runtime/bin/java.exe" ]; then
    JAVA="$DIR/runtime/bin/java.exe"
else
    JAVA="$DIR/runtime/bin/java"
fi

if [ ! -f "$JAVA" ]; then
    echo "错误: 未找到内置 JRE ($DIR/runtime/bin/java 或 java.exe)"
    echo "请确保 runtime/ 目录完整"
    exit 1
fi

echo "启动 ZooKeeper 管控台..."
echo "访问地址: http://localhost:${SERVER_PORT:-2188}"
echo ""

exec "$JAVA" -jar "$JAR" "$@"
