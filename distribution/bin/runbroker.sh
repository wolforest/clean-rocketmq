#!/bin/sh

# Launch a broker process:
#   sh runbroker.sh <main class> [args]
# Usually started by mqbroker.

. "$(cd "$(dirname "$0")" && pwd)/env.sh"

# heap sizes are tunable per environment, JAVA_OPT_EXT still overrides them
apply_env_profile
JAVA_OPT="${JAVA_OPT} -Xms${WOLFMQ_BROKER_XMS} -Xmx${WOLFMQ_BROKER_XMX}"

# keep an OOM heap dump next to the logs for the post-mortem
JAVA_OPT="${JAVA_OPT} -XX:+HeapDumpOnOutOfMemoryError -XX:HeapDumpPath=${WOLFMQ_LOG_DIR}/${WOLFMQ_LOG_NAME:-wolfmq}.hprof"

use_logback_config

run_java "$@"
