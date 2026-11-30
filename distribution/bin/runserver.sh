#!/bin/sh

# Launch a server process (registry):
#   sh runserver.sh <main class> [args]
# Usually started by mqregistry.

. "$(cd "$(dirname "$0")" && pwd)/env.sh"

# the registry only keeps route metadata, a small heap is enough
# (tunable per environment, JAVA_OPT_EXT still overrides these)
JAVA_OPT="${JAVA_OPT} -Xms${WOLFMQ_REGISTRY_XMS:-512m} -Xmx${WOLFMQ_REGISTRY_XMX:-512m}"

# keep an OOM heap dump next to the logs for the post-mortem
JAVA_OPT="${JAVA_OPT} -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=${WOLFMQ_LOG_DIR}/${WOLFMQ_LOG_NAME:-wolfmq}.hprof"

use_logback_config

run_java "$@"
