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

# resolve WOLFMQ_HOME from the given launcher path (follows symlinks) and
# export it. An exported WOLFMQ_HOME wins. Call as:
#   resolve_wolfmq_home "$0"
resolve_wolfmq_home ()
{
    if [ -n "$WOLFMQ_HOME" ]; then
        export WOLFMQ_HOME
        return
    fi

    PRG=$(readlink -f "$1" 2>/dev/null || echo "$1")
    WOLFMQ_HOME=`cd "$(dirname "$PRG")/.." && pwd` || error_exit "cannot resolve WOLFMQ_HOME from $1"
    export WOLFMQ_HOME
}
