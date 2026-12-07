# bin-test 公共脚手架：沙箱、fake 命令注入、断言助手。由 bats 文件 load。
#
# 结构：
#   sandbox setup   —— setup_sandbox 依次执行 create/copy/init/install/export 各步
#   scenario        —— 构造场景数据（add_process / write_pid_file）
#   assertions      —— 断言助手（java_invoked_with）

BIN_SRC_DIR="$(cd "$(dirname "${BATS_TEST_FILENAME}")/../bin" && pwd)"

# 沙箱内共享状态：setup 步骤写入，fake 命令与断言读取
SANDBOX=""
FAKEBIN=""
FAKE_JAVA_LOG=""
PROCESSES_FILE=""
ALIVE_FILE=""
SURVIVES_FILE=""

#===========================================================================================
# sandbox setup
#===========================================================================================
# 搭建隔离沙箱：PATH 前置 fakebin，JAVA_HOME 指向 fakehome，
# WOLFMQ_HOME/WOLFMQ_LOG_DIR 指向沙箱；被测脚本从真实 bin/ 复制（始终测当前代码）。
setup_sandbox() {
    create_sandbox
    copy_scripts_under_test
    init_scenario_files
    install_fake_java
    install_fake_pgrep
    install_fake_ps
    install_fake_kill
    export_sandbox_environment
}

create_sandbox() {
    SANDBOX=$(mktemp -d "${TMPDIR:-/tmp}/wolfmq-bin-test.XXXXXX")
    # 规范化：TMPDIR 带尾部斜杠时 mktemp 保留路径中的 //，而 $(pwd) 会折叠
    # 双斜杠，两者不一致会让相对路径的断言失败
    SANDBOX=$(cd "$SANDBOX" && pwd)
    FAKEBIN="$SANDBOX/fakebin"
    mkdir -p "$FAKEBIN" "$SANDBOX/bin/lib" "$SANDBOX/bin/utils" \
        "$SANDBOX/conf" "$SANDBOX/fakehome/bin"
}

# 被测对象：真实 bin 脚本的副本（而不是写死的快照）
copy_scripts_under_test() {
    cp "$BIN_SRC_DIR/mqshutdown" "$SANDBOX/bin/"
    for f in mqbroker mqregistry mqstart; do
        [ -f "$BIN_SRC_DIR/$f" ] && cp "$BIN_SRC_DIR/$f" "$SANDBOX/bin/"
    done
    for f in launcher.sh jvm.sh runbroker.sh runserver.sh; do
        [ -f "$BIN_SRC_DIR/lib/$f" ] && cp "$BIN_SRC_DIR/lib/$f" "$SANDBOX/bin/lib/"
    done
    chmod +x "$SANDBOX/bin"/* "$SANDBOX/bin/lib"/*.sh
}

# 进程剧本三个文件：processes（每行 "pid mainClass 其余参数"）、
# alive（存活集）、survives（SIGTERM 豁免集，模拟杀不死）
init_scenario_files() {
    PROCESSES_FILE="$SANDBOX/processes"
    ALIVE_FILE="$SANDBOX/alive"
    SURVIVES_FILE="$SANDBOX/survives"
    : > "$PROCESSES_FILE"
    : > "$ALIVE_FILE"
    : > "$SURVIVES_FILE"
}

# fake java：-version 报 25（通过版本锁，与 pom 的 java.version 一致）；
# 其余调用记录到 FAKE_JAVA_LOG，可选 FAKE_JAVA_LIFETIME 控制存活时长
# （mqstart 的存活检测需要）
install_fake_java() {
    cat > "$SANDBOX/fakehome/bin/java" <<'EOF'
#!/bin/sh
if [ "${1:-}" = "-version" ]; then
    echo 'openjdk version "25.0.3"' >&2
    exit 0
fi
printf '%s\n' "$*" >> "${FAKE_JAVA_LOG:?}"
[ -n "${FAKE_JAVA_LIFETIME:-}" ] && sleep "$FAKE_JAVA_LIFETIME"
exit 0
EOF
    chmod +x "$SANDBOX/fakehome/bin/java"
}

# fake pgrep：调用形态 pgrep -f "<ERE>"，从进程剧本按 ERE 过滤输出 pid 列
install_fake_pgrep() {
    cat > "$FAKEBIN/pgrep" <<'EOF'
#!/bin/sh
# 调用形态: pgrep -f "<ERE>"；$1=-f $2=ERE
grep -E "${2:-}" "${PROCESSES_FILE:?}" 2>/dev/null | awk '{print $1}'
EOF
    chmod +x "$FAKEBIN/pgrep"
}

# fake ps：支持 ps -p PID -o command=（回显剧本行）与 ps -o stat= -p PID（存活→S，否则 Z）
install_fake_ps() {
    cat > "$FAKEBIN/ps" <<'EOF'
#!/bin/sh
PROCESSES="${PROCESSES_FILE:?}"
ALIVE="${ALIVE_FILE:?}"
pid=""; fmt=""; prev=""
for a in "$@"; do
  if [ "$prev" = "-p" ]; then pid=$a; prev=""; continue; fi
  if [ "$prev" = "-o" ]; then fmt=$a; prev=""; continue; fi
  case "$a" in
    -p) prev="-p" ;;
    -o) prev="-o" ;;
  esac
done
line=$(grep -E "^${pid} " "$PROCESSES" 2>/dev/null)
[ -n "$line" ] || exit 1
if [ "$fmt" = "stat" ]; then
    p=${line%% *}
    if grep -qx "$p" "$ALIVE" 2>/dev/null; then echo "S"; else echo "Z"; fi
else
    echo "java -XX ${line#* }"
fi
EOF
    chmod +x "$FAKEBIN/ps"
}

# 场景查询助手：kill() 依赖它们，必须一起 export -f，子 bash 才能看到
scenario_registered() { grep -qE "^${1} " "$PROCESSES_FILE" 2>/dev/null; }
scenario_alive() { grep -qx "$1" "$ALIVE_FILE" 2>/dev/null; }
scenario_survives() { grep -qx "$1" "$SURVIVES_FILE" 2>/dev/null; }
# 从存活集移除；注意 grep -vx 在输出为空（只剩该 pid）时退出码为 1，
# 不能用 && 串联 mv
scenario_drop() {
    grep -vx "$1" "$ALIVE_FILE" > "$ALIVE_FILE.tmp" 2>/dev/null || true
    mv "$ALIVE_FILE.tmp" "$ALIVE_FILE"
}

# fake kill：不能用 PATH 劫持 —— kill 是 shell 内建命令。
# 改为 bash 函数注入（export -f kill），因此涉及 kill 的被测脚本必须
# 以 `run bash` 调用（bash 中函数优先于内建）。
# 语义：-0 探测存活；SIGTERM 移出存活集（survives 名单豁免 = 模拟杀不死）；
# -9 无条件移除（FAKE_KILL9_FAILS=1 时模拟不可中断）。
install_fake_kill() {
    # shellcheck disable=SC2329,SC2317  # 通过 export -f 注入子进程，非直接调用
    kill() {
        local op="${1:-}"
        [ $# -gt 0 ] && shift
        local p

        case "$op" in
            -0)
                # 剧本内登记的 pid 以存活集为准（避免本机真实 pid 复用误判），
                # 未登记的交给真正的 kill（如 mqstart 对存活子进程的探活）
                for p in "$@"; do
                    if scenario_registered "$p"; then
                        scenario_alive "$p" && return 0
                        continue
                    fi
                    builtin kill -0 "$p" 2>/dev/null && return 0
                done
                return 1
                ;;
            -9)
                for p in "$@"; do
                    # FAKE_KILL9_FAILS=1 模拟不可中断进程：-9 也杀不死
                    [ "${FAKE_KILL9_FAILS:-}" = "1" ] && continue
                    scenario_alive "$p" && scenario_drop "$p"
                done
                return 0
                ;;
            *)
                # SIGTERM（及默认信号）：移出存活集，survives 名单豁免
                for p in "$@"; do
                    scenario_alive "$p" && ! scenario_survives "$p" && scenario_drop "$p"
                done
                return 0
                ;;
        esac
    }
    export -f kill scenario_registered scenario_alive scenario_survives scenario_drop
}

# 环境注入：PATH 前置 fakebin，JAVA_HOME 指向 fakehome，
# WOLFMQ_HOME/WOLFMQ_LOG_DIR 指向沙箱，java 调用记录落 java-args.log
export_sandbox_environment() {
    PATH="$FAKEBIN:$SANDBOX/fakehome/bin:$PATH"
    JAVA_HOME="$SANDBOX/fakehome"
    export JAVA_HOME PATH
    export PROCESSES_FILE ALIVE_FILE SURVIVES_FILE

    WOLFMQ_LOG_DIR="$SANDBOX/log"
    mkdir -p "$WOLFMQ_LOG_DIR"
    export WOLFMQ_LOG_DIR
    export WOLFMQ_HOME="$SANDBOX"

    FAKE_JAVA_LOG="$SANDBOX/java-args.log"
    : > "$FAKE_JAVA_LOG"
    export FAKE_JAVA_LOG
}

#===========================================================================================
# scenario builders
#===========================================================================================
# 登记一个假进程（pid 主类 其余命令行...），并标记为存活
add_process() {
    echo "$1 $2 ${*:3}" >> "$PROCESSES_FILE"
    echo "$1" >> "$ALIVE_FILE"
}

# 把 pid 写进对应 pid 文件
write_pid_file() {
    echo "$1" > "$WOLFMQ_LOG_DIR/$2.pid"
}

#===========================================================================================
# assertions
#===========================================================================================
# java 调用记录里存在同时包含两段文本的行。
# 带 2s 重试：mqstart 的 broker 子进程是 nohup 后台启动，写日志与父进程
# 退出存在竞态，立即断言会偶发失败
java_invoked_with() { # mainClass expectedArg
    n=0
    until grep -F "$1" "$FAKE_JAVA_LOG" 2>/dev/null | grep -F -- "$2" >/dev/null; do
        n=$((n + 1))
        [ "$n" -ge 20 ] && return 1
        sleep 0.1
    done
    return 0
}
