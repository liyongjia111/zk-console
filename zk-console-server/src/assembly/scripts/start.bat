@echo off
REM ZooKeeper 管控台启动脚本 (Windows)
REM 用法: start.bat [--server.port=2188] [其他 Spring Boot 参数]

set DIR=%~dp0
for %%f in ("%DIR%zk-console-server-*.jar") do set JAR=%%f
set JAVA=%DIR%runtime\bin\java.exe

if not exist "%JAVA%" (
    echo 错误: 未找到内置 JRE (%JAVA%)
    echo 请确保 runtime\ 目录完整
    exit /b 1
)

echo 启动 ZooKeeper 管控台...
echo 访问地址: http://localhost:2188
echo.

"%JAVA%" -jar "%JAR%" %*
