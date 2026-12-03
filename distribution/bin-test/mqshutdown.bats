#!/usr/bin/env bats

# mqshutdown 行为矩阵：pid 文件校验/回退/清理、优雅关停、强杀、ERROR 路径、分支

setup() {
    load helpers
    setup_sandbox
}

teardown() {
    unset WOLFMQ_SHUTDOWN_TIMEOUT FAKE_KILL9_FAILS || true
}

@test "-h 打印详细用法并退出 0" {
    run bash "$SANDBOX/bin/mqshutdown" -h
    [ "$status" -eq 0 ]
    [[ "$output" == *"Usage: sh mqshutdown {broker|registry|all}"* ]]
    [[ "$output" == *"broker|registry"* ]]
    [[ "$output" == *"all"* ]]
}

@test "--help 与 -h 等价（exit 0）" {
    run bash "$SANDBOX/bin/mqshutdown" --help
    [ "$status" -eq 0 ]
}

@test "未知目标名：简短 usage + exit 1" {
    run bash "$SANDBOX/bin/mqshutdown" foo
    [ "$status" -eq 1 ]
    [[ "$output" == *"Usage: sh mqshutdown {broker|registry|all}"* ]]
}

@test "无进程：No mqbroker running + exit 1 + 清理陈旧 pid 文件" {
    write_pid_file "garbage" broker
    run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 1 ]
    [[ "$output" == *"No mqbroker running."* ]]
    [ ! -f "$WOLFMQ_LOG_DIR/broker.pid" ]
}

@test "all（无进程）：先 broker 后 registry，两条 No 提示" {
    run bash "$SANDBOX/bin/mqshutdown" all
    [ "$status" -eq 1 ]
    [[ "$output" == *"No mqbroker running."* ]]
    [[ "$output" == *"No mqregistry running."* ]]
    # 顺序：broker 的提示在 registry 之前
    a=$(echo "$output" | grep -n "No mqbroker" | cut -d: -f1)
    r=$(echo "$output" | grep -n "No mqregistry" | cut -d: -f1)
    [ "$a" -lt "$r" ]
}

@test "pid 文件非数字：忽略并回退 pgrep（按主类停止）" {
    write_pid_file "garbage" broker
    add_process 555 com.wolfmq.broker.Broker -p /x

    run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 0 ]
    [[ "$output" == *"mqbroker(555) stopped."* ]]
    [ ! -f "$WOLFMQ_LOG_DIR/broker.pid" ]
}

@test "pid 文件数字但进程已死：回退 pgrep 找不到 → exit 1" {
    write_pid_file "999" broker    # 999 不在进程剧本里

    run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 1 ]
    [[ "$output" == *"No mqbroker running."* ]]
}

@test "happy path：pid 文件命中 → SIGTERM 记录、优雅停止、pid 文件清理" {
    add_process 555 com.wolfmq.broker.Broker -p /x
    write_pid_file "555" broker

    run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 0 ]
    [[ "$output" == *"The mqbroker(555) is running..."* ]]
    [[ "$output" == *"mqbroker(555) stopped."* ]]
    [ ! -f "$WOLFMQ_LOG_DIR/broker.pid" ]

    # SIGTERM 已被 fake kill 记录，且进程被移出存活集
    ! grep -qx "555" "$ALIVE_FILE"
}

@test "pgrep 回退：无 pid 文件也能按主类停止" {
    add_process 555 com.wolfmq.broker.Broker -p /x

    run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 0 ]
    [[ "$output" == *"mqbroker(555) stopped."* ]]
}

@test "多 PID：pgrep 返回两个 pid 全部停止" {
    add_process 111 com.wolfmq.broker.Broker -p /a
    add_process 222 com.wolfmq.broker.Broker -p /b

    run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 0 ]
    [[ "$output" == *"111"* ]]
    [[ "$output" == *"222"* ]]
    ! grep -qx "111" "$ALIVE_FILE"
    ! grep -qx "222" "$ALIVE_FILE"
}

@test "强杀路径：SIGTERM 杀不死 → SIGKILL 成功 → exit 0" {
    add_process 555 com.wolfmq.broker.Broker -p /x
    echo "555" > "$SURVIVES_FILE"          # 模拟 SIGTERM 杀不死

    WOLFMQ_SHUTDOWN_TIMEOUT=1 run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 0 ]
    [[ "$output" == *"force kill it."* ]]
    [[ "$output" == *"mqbroker(555) stopped."* ]]
    ! grep -qx "555" "$ALIVE_FILE"
}

@test "ERROR 路径：连 SIGKILL 都无效 → ERROR + exit 1 + pid 文件保留" {
    add_process 555 com.wolfmq.broker.Broker -p /x
    write_pid_file "555" broker
    echo "555" > "$SURVIVES_FILE"
    export FAKE_KILL9_FAILS=1              # 模拟不可中断进程，-9 也无效

    WOLFMQ_SHUTDOWN_TIMEOUT=1 run bash "$SANDBOX/bin/mqshutdown" broker
    [ "$status" -eq 1 ]
    [[ "$output" == *"still running after kill -9."* ]]
    [ -f "$WOLFMQ_LOG_DIR/broker.pid" ]    # 失败时不清理 pid 文件
}

@test "all：两个目标全部停止，且 broker 先于 registry 报告" {
    add_process 111 com.wolfmq.broker.Broker -p /a
    add_process 222 com.wolfmq.registry.Registry -p /b
    write_pid_file "111" broker
    write_pid_file "222" registry

    run bash "$SANDBOX/bin/mqshutdown" all
    [ "$status" -eq 0 ]
    [[ "$output" == *"mqbroker(111) stopped."* ]]
    [[ "$output" == *"mqregistry(222) stopped."* ]]
    broker_line=$(echo "$output" | grep -n "mqbroker(111) stopped" | cut -d: -f1)
    registry_line=$(echo "$output" | grep -n "mqregistry(222) stopped" | cut -d: -f1)
    [ "$broker_line" -lt "$registry_line" ]
}
