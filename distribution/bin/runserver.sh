#!/bin/sh

# Launch a server process (registry):
#   sh runserver.sh <main class> [args]
# Usually started by mqregistry.

. "$(cd "$(dirname "$0")" && pwd)/env.sh"

# the registry only keeps route metadata, so its heap and direct memory stay
# small regardless of the environment profile (JAVA_OPT_EXT still overrides)
apply_env_profile
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_REGISTRY_HEAP}"
JAVA_OPT="${JAVA_OPT} -XX:MaxDirectMemorySize=${WOLFMQ_REGISTRY_DIRECT_MEMORY:-256m}"
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_COLLECTOR_FLAGS} ${WOLFMQ_PRE_TOUCH} ${WOLFMQ_GC_FLAGS} ${WOLFMQ_JIT_FLAGS} ${WOLFMQ_CONTAINER_FLAGS}"
JAVA_OPT="${JAVA_OPT} ${WOLFMQ_OOM_FLAGS} -XX:HeapDumpPath=${WOLFMQ_LOG_DIR}/${WOLFMQ_LOG_NAME:-wolfmq}.hprof"

use_logback_config

run_java "$@"
