#!/bin/sh

# Launch a broker process:
#   sh runbroker.sh <main class> [args]
# Usually started by mqbroker.

. "$(cd "$(dirname "$0")" && pwd)/env.sh"

# heap, direct memory, GC and OOM policy come from the environment profile,
# JAVA_OPT_EXT still overrides them
apply_env_profile
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_BROKER_HEAP}"
JAVA_OPT="${JAVA_OPT} -XX:MaxDirectMemorySize=${WOLFMQ_DIRECT_MEMORY}"
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_COLLECTOR_FLAGS} ${WOLFMQ_PRE_TOUCH} ${WOLFMQ_GC_FLAGS} ${WOLFMQ_JIT_FLAGS} ${WOLFMQ_CONTAINER_FLAGS}"
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_OOM_FLAGS} -XX:HeapDumpPath=${WOLFMQ_LOG_DIR}/${WOLFMQ_LOG_NAME:-wolfmq}.hprof"

use_logback_config

run_java "$@"
