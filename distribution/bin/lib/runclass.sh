#!/bin/sh

# Run a class with the classpath of the distribution:
#   sh bin/lib/runclass.sh <main class> [args]
# Usually started by the benchmark scripts.
#
# It defaults to the benchmark environment profile (heap 2g/4g, direct memory
# 16g, AlwaysPreTouch); override it with WOLFMQ_ENV or tune the JVM with
# JAVA_OPT_EXT.

if [ $# -lt 1 ]; then
    echo "USAGE: sh runclass.sh <main class> [args]"
    exit 1
fi

# the launcher scripts set WOLFMQ_LOG_NAME; the benchmark gets its own
# log/pid name so it does not clobber the broker files
export WOLFMQ_LOG_NAME="${WOLFMQ_LOG_NAME:-benchmark}"
export WOLFMQ_ENV="${WOLFMQ_ENV:-benchmark}"

. "$(cd "$(dirname "$0")" && pwd)/jvm.sh"

apply_env_profile
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_BROKER_HEAP}"
JAVA_OPT="${JAVA_OPT} -XX:MaxDirectMemorySize=${WOLFMQ_DIRECT_MEMORY}"
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_COLLECTOR_FLAGS} ${WOLFMQ_PRE_TOUCH} ${WOLFMQ_GC_FLAGS} ${WOLFMQ_PAUSE_FLAGS} ${WOLFMQ_JIT_FLAGS} ${WOLFMQ_CONTAINER_FLAGS}"
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_OOM_FLAGS}"

use_logback_config

run_java "$@"
