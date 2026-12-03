#!/usr/bin/env bats

# L4 集成：真实 JVM + 真实 lib/* 的启停全链路。
# 门控：需要 WOLFMQ_DIST_DIR 指向发布目录，且 9876/8081 端口空闲；
# 数据目录隔离到沙箱，不触碰 ~/mq 真实数据。

setup() {
    load helpers
    [ -z "${WOLFMQ_DIST_DIR:-}" ] && skip "需要 WOLFMQ_DIST_DIR 指向发布目录（如 distribution/target/wolfmq-0.2.0/wolfmq-0.2.0）"
    if lsof -nP -iTCP:9876 -sTCP:LISTEN >/dev/null 2>&1 || lsof -nP -iTCP:8081 -sTCP:LISTEN >/dev/null 2>&1; then
        skip "9876/8081 已被占用，跳过集成测试"
    fi

    mkdir -p "$SANDBOX/data"
    cp "$WOLFMQ_DIST_DIR/conf/"*.yml "$SANDBOX/conf/"
    printf '\nrootDir: %s/data\n' "$SANDBOX" >> "$SANDBOX/conf/store.yml"
}

teardown() {
    [ -n "${SANDBOX:-}" ] && rm -rf "$SANDBOX"
    unset WOLFMQ_DIST_DIR || true
}

@test "integration: mqstart → broker 就绪 → mqshutdown all 全链路" {
    run sh "$WOLFMQ_DIST_DIR/bin/mqstart" -e develop -p "$SANDBOX/conf"
    [ "$status" -eq 0 ]

    # 等 broker 监听 8081（最长 120s）
    n=0
    until lsof -nP -iTCP:8081 -sTCP:LISTEN >/dev/null 2>&1; do
        sleep 3
        n=$((n + 1))
        [ $n -ge 40 ] && fail "broker 未在 120s 内监听 8081，见 $SANDBOX/broker.out"
    done
    grep -q "Broker start successfully" "$WOLFMQ_LOG_DIR/broker.log"

    # 注册链路验证：enableBrokerRegister 已在源码 conf 启用
    n=0
    until grep -q "register store success" "$WOLFMQ_LOG_DIR/broker.log" 2>/dev/null; do
        sleep 2
        n=$((n + 1))
        [ $n -ge 30 ] && fail "60s 内未见注册成功日志"
    done

    # 全部关停（本用例的进程经 nohup 启动，pid 文件在 WOLFMQ_LOG_DIR）
    run sh "$WOLFMQ_DIST_DIR/bin/mqshutdown" all
    [ "$status" -eq 0 ]
    [[ "$output" == *"mqbroker"* ]]
    [[ "$output" == *"stopped."* ]]
    sleep 1
    ! lsof -nP -iTCP:8081 -sTCP:LISTEN >/dev/null 2>&1
    ! lsof -nP -iTCP:9876 -sTCP:LISTEN >/dev/null 2>&1
}
