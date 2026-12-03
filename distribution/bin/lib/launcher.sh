#!/bin/sh

# Shared shell helpers of the wolfmq scripts (launchers, mqshutdown and the
# run scripts). Pure POSIX shell, no java checks here — the JVM operations
# live in jvm.sh. It is sourced by the other scripts, do not run it directly.

error_exit()
{
    echo "ERROR: $1 !!" >&2
    exit 1
}

# logs of the processes: $WOLFMQ_LOG_DIR/<process>.log and the gc logs
WOLFMQ_LOG_DIR="${WOLFMQ_LOG_DIR:-${HOME}/logs/wolfmq}"

# true if the process of the given pid exists and has not exited yet
pid_is_running()
{
    kill -0 "$1" 2>/dev/null || return 1

    # an exited process is still visible until its parent reaps it
    state=$(ps -o stat= -p "$1" 2>/dev/null)
    case "$state" in
        Z*) return 1 ;;
    esac

    return 0
}

# true once none of the given pids is running anymore; $1 holds one or more
# pids separated by spaces
pids_all_stopped()
{
    for p in $1; do
        pid_is_running "$p" && return 1
    done
    return 0
}

# set $pid to the pid stored in the pid file $pid_file, but only if it is
# numeric and really runs the expected main class $main_class; sets $pid
# empty otherwise. Sets a global marker $pid_file_garbage=1 when the file
# exists but holds a non-numeric value — such a file is stale garbage no
# instance could have written, and the caller may clean it even when
# falling back. Called directly by resolve_pid (no command substitution).
# shellcheck disable=SC2154  # pid_file/main_class 由 resolve_target 设置
pid_from_pid_file()
{
    pid=""

    [ -f "$pid_file" ] || return

    candidate=$(cat "$pid_file" 2>/dev/null)
    case "$candidate" in
        ''|*[!0-9]*)
            pid_file_garbage=1
            return
        ;;
    esac

    if ps -p "$candidate" -o command= 2>/dev/null | grep -Eq " ${main_class}( |$)"; then
        pid=$candidate
    fi
}

# echo the pids of every java process running the expected main class $1,
# matched exactly so that e.g. BrokerBootstrap is not taken for Broker
pid_from_process_list()
{
    pgrep -f " ${1}( |$)"
}

# resolve the pid of the target identified by the pid file $1 and the main
# class $2: the pid file first (after validating it), then the process list
# as the fallback. Sets pid and pid_from_file (=1 when the pid came from the
# pid file, empty otherwise) — the caller decides whether to clean up the
# pid file based on that marker.
resolve_pid()
{
    pid=""
    pid_from_file=""
    # shellcheck disable=SC2034  # pid_file_garbage 由 mqshutdown 的 stop_target 消费
    pid_file_garbage=""

    # 直接调用而非命令替换：pid_file_garbage 副作用不能丢在子 shell 里
    pid_from_pid_file
    if [ -n "$pid" ]; then
        # shellcheck disable=SC2034
        pid_from_file=1
        return
    fi

    pid=$(pid_from_process_list "$main_class")
}

# stop the pids in $pid (one or more, space separated) belonging to the
# process named $1: SIGTERM, wait $2 seconds for a graceful stop, then
# SIGKILL and verify. Echoes the progress messages. Returns non-zero if a
# pid survived even the SIGKILL.
stop_pids()
{
    process_name=$1
    grace_seconds=$2

    echo "The mq${process_name}(${pid}) is running..."
    for p in ${pid}; do
        kill "$p" || return 1
    done
    echo "Send shutdown request to mq${process_name}(${pid}) OK"

    # wait for the graceful shutdown
    if ! pids_all_stopped "$pid"; then
        i=0
        while [ "$i" -lt "$grace_seconds" ]; do
            pids_all_stopped "$pid" && break
            sleep 1
            i=$((i + 1))
        done
    fi

    if ! pids_all_stopped "$pid"; then
        echo "mq${process_name}(${pid}) did not stop within ${grace_seconds}s, force kill it."
        for p in ${pid}; do
            kill -9 "$p"
        done

        # a process in uninterruptible sleep can ignore even SIGKILL, verify it
        sleep 1
        if ! pids_all_stopped "$pid"; then
            echo "ERROR: mq${process_name}(${pid}) is still running after kill -9." >&2
            return 1
        fi
    fi

    return 0
}

# resolve WOLFMQ_HOME from the given launcher path (follows symlinks) and
# export it. An exported WOLFMQ_HOME wins. depth is the number of directory
# levels between the script and WOLFMQ_HOME: 1 for the bin/ entries
# (default), 2 for the run scripts in bin/lib/. Call as:
#   resolve_wolfmq_home "$0"       # bin/ entries
#   resolve_wolfmq_home "$0" 2     # bin/lib/ run scripts
resolve_wolfmq_home()
{
    if [ -n "$WOLFMQ_HOME" ]; then
        export WOLFMQ_HOME
        return
    fi

    depth="${2:-1}"
    parent=""
    i=0
    while [ $i -lt "$depth" ]; do
        parent="../$parent"
        i=$((i + 1))
    done

    PRG=$(readlink -f "$1" 2>/dev/null || echo "$1")
    WOLFMQ_HOME=$(cd "$(dirname "$PRG")/$parent" && pwd) || error_exit "cannot resolve WOLFMQ_HOME from $1"
    export WOLFMQ_HOME
}

# echo the given path in its absolute form: a relative path gets the current
# working directory prepended, an absolute path is returned unchanged
#   config_path=$(absolute_path "$config_path")
absolute_path()
{
    case "$1" in
        /*) printf '%s' "$1" ;;
        *) printf '%s' "$(pwd)/$1" ;;
    esac
}
