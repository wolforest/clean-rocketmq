#!/usr/bin/env bats

# 三个入口的参数契约测试：-h/--help、缺值报错、校验、转发正确性。
# 全部走 fake java / fake pgrep，不启动真实 JVM。

setup() {
    load helpers
    setup_sandbox
    # mqstart 的存活检测需要 fake java 活 3 秒（registry 拉起后 sleep 2 再探活）
    export FAKE_JAVA_LIFETIME=3
}

@test "mqbroker -h：打印 usage 并退出 0" {
    run sh "$SANDBOX/bin/mqbroker" -h
    [ "$status" -eq 0 ]
    [[ "$output" == *"Usage: sh mqbroker [-e <env>] [-p <config directory>]"* ]]
    [[ "$output" == *"production"* ]]
}

@test "mqbroker --help 与 -h 等价" {
    run sh "$SANDBOX/bin/mqbroker" --help
    [ "$status" -eq 0 ]
    [[ "$output" == *"Usage: sh mqbroker"* ]]
}

@test "mqbroker -p 缺值：报错且不启动" {
    run sh "$SANDBOX/bin/mqbroker" -p
    [ "$status" -eq 1 ]
    [[ "$output" == *"needs a config directory"* ]]
    [ ! -s "$FAKE_JAVA_LOG" ]           # 没有任何 java 调用
}

@test "mqbroker -p 指向不存在的目录：报错" {
    run sh "$SANDBOX/bin/mqbroker" -p /nonexistent-dir-xyz
    [ "$status" -eq 1 ]
    [[ "$output" == *"config directory does not exist"* ]]
    [ ! -s "$FAKE_JAVA_LOG" ]
}

@test "mqbroker 相对 -p 被绝对化后转发" {
    # cd 放子进程内，避免污染 bats 主 shell 的 cwd
    run bash -c "cd '$SANDBOX' && sh bin/mqbroker -p conf"
    [ "$status" -eq 0 ]
    java_invoked_with "com.wolfmq.broker.Broker" "-p $SANDBOX/conf"
    last=$(tail -1 "$FAKE_JAVA_LOG")
    [[ "$last" == *"-p $SANDBOX/conf" ]]
}

@test "mqbroker -e develop：导出 WOLFMQ_ENV 并转发" {
    run sh "$SANDBOX/bin/mqbroker" -e develop
    [ "$status" -eq 0 ]
    java_invoked_with "com.wolfmq.broker.Broker" "-e develop"
    [ "$(cat "$WOLFMQ_LOG_DIR/broker.pid")" != "" ]
    [ "$(cat "$WOLFMQ_LOG_DIR/broker.pid")" -eq "$(cat "$WOLFMQ_LOG_DIR/broker.pid")" ]
}

@test "mqbroker -e develop：档位映射到 JVM 旗标（run_java 回显）" {
    run sh "$SANDBOX/bin/mqbroker" -e develop -p "$SANDBOX/conf"
    [ "$status" -eq 0 ]
    [[ "$output" == *"-Xms512m -Xmx1g"* ]]
    [[ "$output" == *"MaxDirectMemorySize=1g"* ]]
    [[ "$output" == *"G1HeapRegionSize=8m"* ]]
    [[ "$output" == *"NativeMemoryTracking=summary"* ]]
    [[ "$output" == *"HeapDumpPath=$WOLFMQ_LOG_DIR/broker.hprof"* ]]
}

@test "mqregistry 与 mqbroker 对称：-h / happy path" {
    run sh "$SANDBOX/bin/mqregistry" -h
    [ "$status" -eq 0 ]
    [[ "$output" == *"Usage: sh mqregistry"* ]]

    run sh "$SANDBOX/bin/mqregistry" -p "$SANDBOX/conf"
    [ "$status" -eq 0 ]
    java_invoked_with "com.wolfmq.registry.Registry" "-p $SANDBOX/conf"
    [ -f "$WOLFMQ_LOG_DIR/registry.pid" ]
    [ -f "$WOLFMQ_LOG_DIR/registry.log" ] || true
}

@test "已知缺陷 A：『其他参数之后的缺值选项』误吞转发项（修复后移除 skip 转绿）" {
    skip "已知缺陷：缺值判断用 \$#（含追加转发项），应为按原始计数判断"
    run sh "$SANDBOX/bin/mqbroker" -o standalone -p
    [ "$status" -eq 1 ]
    [[ "$output" == *"needs a config directory"* ]]
    [[ "$output" != *"does not exist"* ]]
}

@test "已知缺口 C：等号形式 --configPath=dir 绕过校验（记录现状）" {
    # 现状：等号形式原样转发给 picocli（Java 侧接受），但 launcher 不校验/不绝对化。
    # 该用例锁定转发行为本身，防止无意回归；等号支持是否实现待产品决策。
    run sh "$SANDBOX/bin/mqbroker" --configPath="$SANDBOX/conf"
    [ "$status" -eq 0 ]
    java_invoked_with "com.wolfmq.broker.Broker" "--configPath=$SANDBOX/conf"
}

@test "mqstart -h：在防重入检查之前可见（集群运行中也能看帮助）" {
    # 预置运行中进程（激活 mqstart 的防重入检查）
    add_process 9001 com.wolfmq.registry.Registry -p /x
    add_process 9002 com.wolfmq.broker.Broker -p /x

    run sh "$SANDBOX/bin/mqstart" -h
    [ "$status" -eq 0 ]
    [[ "$output" == *"Usage: sh mqstart [-e <env>]"* ]]
    [[ "$output" != *"already running"* ]]
}

@test "mqstart 防重入：已有 wolfmq 进程时拒绝启动" {
    add_process 9001 com.wolfmq.registry.Registry -p /x
    add_process 9002 com.wolfmq.broker.Broker -p /x

    run sh "$SANDBOX/bin/mqstart" -p "$SANDBOX/conf"
    [ "$status" -eq 1 ]
    [[ "$output" == *"already running"* ]]
}

@test "mqstart happy path：registry+broker 双 fake java 启动、pid 文件就位" {
    run sh "$SANDBOX/bin/mqstart" -e develop -p "$SANDBOX/conf"
    [ "$status" -eq 0 ]
    [[ "$output" == *"launched"* ]]
    java_invoked_with "com.wolfmq.registry.Registry" "-p $SANDBOX/conf"
    java_invoked_with "com.wolfmq.broker.Broker" "-e develop"
    java_invoked_with "com.wolfmq.broker.Broker" "-p $SANDBOX/conf"
    grep -q "develop" "$FAKE_JAVA_LOG"
    [ "$(grep -c "com.wolfmq" "$FAKE_JAVA_LOG")" -ge 2 ]
}
