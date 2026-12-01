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
    up=""
    i=0
    while [ $i -lt "$depth" ]; do
        up="../$up"
        i=$((i + 1))
    done

    PRG=$(readlink -f "$1" 2>/dev/null || echo "$1")
    WOLFMQ_HOME=$(cd "$(dirname "$PRG")/$up" && pwd) || error_exit "cannot resolve WOLFMQ_HOME from $1"
    export WOLFMQ_HOME
}
