#!/bin/sh

# Shared shell helpers of the wolfmq scripts (launchers, mqshutdown and the
# run scripts). Pure POSIX shell, no java checks here — the JVM operations
# live in jvm.sh. It is sourced by the other scripts, do not run it directly.

error_exit ()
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

# resolve WOLFMQ_HOME from the given launcher path (follows symlinks) and
# export it. An exported WOLFMQ_HOME wins. depth is the number of directory
# levels between the script and WOLFMQ_HOME: 1 for the bin/ entries
# (default), 2 for the run scripts in bin/lib/. Call as:
#   resolve_wolfmq_home "$0"       # bin/ entries
#   resolve_wolfmq_home "$0" 2     # bin/lib/ run scripts
resolve_wolfmq_home ()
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
