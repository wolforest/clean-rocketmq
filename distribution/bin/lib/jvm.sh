#!/bin/sh

# JVM related operations: locate and lock the JDK, assemble the JVM options
# from the environment profile, and run the JVM. It is sourced by the run
# scripts (bin/lib/runbroker.sh, bin/lib/runserver.sh, bin/lib/runclass.sh),
# do not run it directly.
#
# Flow of this file: the main section at the bottom runs at source time —
# locate the JDK, resolve WOLFMQ_HOME/CLASSPATH, initialize WOLFMQ_ENV/WOLFMQ_GC
# and the base JAVA_OPT. The run scripts then call apply_env_profile() to add
# the per-environment flags, use_logback_config() for the logback wiring and
# finally run_java() to exec the JVM.

. "$(cd "$(dirname "$0")" && pwd)/launcher.sh"

# wolfmq and its dependencies are compiled with --enable-preview, so a release
# can only run on the JDK it was compiled with.
# Keep it in sync with java.version of the root pom.
JAVA_MAJOR_VERSION_REQUIRED=21

#===========================================================================================
# JDK location and version lock
#===========================================================================================
find_java_home()
{
    [ -e "$JAVA_HOME/bin/java" ] && return

    case "$(uname)" in
        Darwin)
            JAVA_HOME=$(/usr/libexec/java_home 2>/dev/null)
        ;;
        *)
            JAVAC_PATH=$(command -v javac 2>/dev/null)
            [ -n "$JAVAC_PATH" ] && JAVA_HOME=$(dirname "$(dirname "$(readlink -f "$JAVAC_PATH")")")
        ;;
    esac

    # sdkman, jenv and some package managers put java on PATH without setting JAVA_HOME
    JAVA_ON_PATH=$(command -v java 2>/dev/null)
    if [ -n "$JAVA_ON_PATH" ]; then
        JAVA_ON_PATH=$(readlink -f "$JAVA_ON_PATH" 2>/dev/null || echo "$JAVA_ON_PATH")
        JAVA_ON_PATH=$(dirname "$(dirname "$JAVA_ON_PATH")")
    fi

    # pick the first candidate that really holds a java binary
    for JAVA_HOME in "$JAVA_HOME" "$JAVA_ON_PATH" "$HOME/jdk/java" /usr/java; do
        [ -e "$JAVA_HOME/bin/java" ] && return
    done

    error_exit "Please set the JAVA_HOME variable in your environment, wolfmq needs JDK $JAVA_MAJOR_VERSION_REQUIRED!"
}

check_java_version()
{
    JAVA_VERSION=$("$JAVA_HOME/bin/java" -version 2>&1 | head -1 | cut -d'"' -f2)
    JAVA_MAJOR_VERSION=$(echo "$JAVA_VERSION" | cut -d. -f1 | sed 's/[^0-9].*//')

    [ "$JAVA_MAJOR_VERSION" = "$JAVA_MAJOR_VERSION_REQUIRED" ] || error_exit "wolfmq needs JDK $JAVA_MAJOR_VERSION_REQUIRED, but ${JAVA_HOME:-JAVA_HOME} is java ${JAVA_VERSION:-unknown}. Please set JAVA_HOME to JDK $JAVA_MAJOR_VERSION_REQUIRED."
}

locate_java()
{
    find_java_home
    check_java_version

    export JAVA_HOME
    export JAVA="$JAVA_HOME/bin/java"
}

#===========================================================================================
# working directory and classpath
#===========================================================================================
# the run scripts live in bin/lib/, two levels below WOLFMQ_HOME; the
# launchers already export WOLFMQ_HOME, resolve_wolfmq_home covers a direct
# run of the run scripts
init_runtime_paths()
{
    resolve_wolfmq_home "$0" 2
    export BASE_DIR="$WOLFMQ_HOME"

    # only add the classpath once, jvm.sh is sourced once per process
    case ":${CLASSPATH}:" in
        *":${BASE_DIR}/conf:"*) ;;
        *) export CLASSPATH=".:${BASE_DIR}/conf:${BASE_DIR}/lib/*:${CLASSPATH}" ;;
    esac
}

#===========================================================================================
# environment selection
#===========================================================================================
init_environment_selection()
{
    # running environment: embedded, develop, production, docker, benchmark
    # selected by the -e/--env option of the launchers, or exported by the operator
    WOLFMQ_ENV="${WOLFMQ_ENV:-production}"
    export WOLFMQ_ENV

    # garbage collector: g1 (default) or zgc. On JDK 21 zgc is non-generational;
    # the generational (default) form is available from JDK 23 on.
    WOLFMQ_GC="${WOLFMQ_GC:-g1}"
    export WOLFMQ_GC
}

#===========================================================================================
# base JVM options (environment independent)
#===========================================================================================
init_base_java_options()
{
    # JAVA_OPT_EXT is appended last, so that it can override the options below.
    JAVA_OPT="${JAVA_OPT} -XX:MetaspaceSize=128m -XX:-OmitStackTraceInFastThrow"

    # the dependency jars are compiled with --enable-preview
    JAVA_OPT="${JAVA_OPT} --enable-preview"

    # gc log of the unified JVM logging
    JAVA_OPT="${JAVA_OPT} -Xlog:gc*:file=${WOLFMQ_LOG_DIR}/gc_%p_%t.log:time,tags:filecount=5,filesize=30M"

    # OOM heap dump location (the OOM trigger flags come from the env profile)
    JAVA_OPT="${JAVA_OPT} -XX:HeapDumpPath=${WOLFMQ_LOG_DIR}/${WOLFMQ_LOG_NAME:-wolfmq}.hprof"
}

#===========================================================================================
# environment profile
#===========================================================================================
# map the running environment to JVM memory and GC defaults. The per-process
# WOLFMQ_*_XMS/XMX variables still override the profile heap (set them before
# starting), except in docker which sizes the heap from the container quota.
# shellcheck disable=SC2034  # the profile outputs are consumed by the run scripts
apply_env_profile()
{
    case "${WOLFMQ_ENV}" in
        embedded)
            WOLFMQ_BROKER_XMS="${WOLFMQ_BROKER_XMS:-128m}"
            WOLFMQ_BROKER_XMX="${WOLFMQ_BROKER_XMX:-256m}"
            WOLFMQ_REGISTRY_XMS="${WOLFMQ_REGISTRY_XMS:-64m}"
            WOLFMQ_REGISTRY_XMX="${WOLFMQ_REGISTRY_XMX:-128m}"
            WOLFMQ_DIRECT_MEMORY="${WOLFMQ_DIRECT_MEMORY:-256m}"
            WOLFMQ_PRE_TOUCH=""
            WOLFMQ_GC_FLAGS="-XX:G1HeapRegionSize=8m"
            WOLFMQ_PAUSE_FLAGS="-XX:MaxGCPauseMillis=200"
            WOLFMQ_JIT_FLAGS="-XX:TieredStopAtLevel=1"
            WOLFMQ_CONTAINER_FLAGS=""
            WOLFMQ_OOM_FLAGS="-XX:+HeapDumpOnOutOfMemoryError"
            ;;
        develop)
            WOLFMQ_BROKER_XMS="${WOLFMQ_BROKER_XMS:-512m}"
            WOLFMQ_BROKER_XMX="${WOLFMQ_BROKER_XMX:-1g}"
            WOLFMQ_REGISTRY_XMS="${WOLFMQ_REGISTRY_XMS:-128m}"
            WOLFMQ_REGISTRY_XMX="${WOLFMQ_REGISTRY_XMX:-256m}"
            WOLFMQ_DIRECT_MEMORY="${WOLFMQ_DIRECT_MEMORY:-1g}"
            WOLFMQ_PRE_TOUCH=""
            WOLFMQ_GC_FLAGS="-XX:G1HeapRegionSize=8m"
            WOLFMQ_PAUSE_FLAGS=""
            WOLFMQ_JIT_FLAGS="-XX:TieredStopAtLevel=1"
            WOLFMQ_CONTAINER_FLAGS=""
            WOLFMQ_OOM_FLAGS="-XX:+HeapDumpOnOutOfMemoryError -XX:NativeMemoryTracking=summary"
            ;;
        docker)
            # size the heap from the container quota, absolute -Xms/-Xmx would
            # ignore the cgroup limit, so the XMS/XMX overrides don't apply here
            WOLFMQ_BROKER_HEAP="-XX:InitialRAMPercentage=50.0 -XX:MaxRAMPercentage=75.0"
            WOLFMQ_REGISTRY_HEAP="-XX:InitialRAMPercentage=25.0 -XX:MaxRAMPercentage=50.0"
            WOLFMQ_DIRECT_MEMORY="${WOLFMQ_DIRECT_MEMORY:-2g}"
            WOLFMQ_PRE_TOUCH=""
            WOLFMQ_GC_FLAGS="-XX:G1HeapRegionSize=8m"
            WOLFMQ_PAUSE_FLAGS=""
            WOLFMQ_JIT_FLAGS=""
            WOLFMQ_CONTAINER_FLAGS="-XX:+UseContainerSupport -XX:+PrintContainerInfo"
            WOLFMQ_OOM_FLAGS="-XX:+ExitOnOutOfMemoryError -XX:+HeapDumpOnOutOfMemoryError"
            ;;
        benchmark)
            WOLFMQ_BROKER_XMS="${WOLFMQ_BROKER_XMS:-2g}"
            WOLFMQ_BROKER_XMX="${WOLFMQ_BROKER_XMX:-4g}"
            WOLFMQ_REGISTRY_XMS="${WOLFMQ_REGISTRY_XMS:-512m}"
            WOLFMQ_REGISTRY_XMX="${WOLFMQ_REGISTRY_XMX:-512m}"
            WOLFMQ_DIRECT_MEMORY="${WOLFMQ_DIRECT_MEMORY:-16g}"
            WOLFMQ_PRE_TOUCH="-XX:+AlwaysPreTouch"
            WOLFMQ_GC_FLAGS="-XX:G1HeapRegionSize=16m"
            WOLFMQ_PAUSE_FLAGS="-XX:MaxGCPauseMillis=500"
            WOLFMQ_JIT_FLAGS="-XX:ReservedCodeCacheSize=512m"
            WOLFMQ_CONTAINER_FLAGS=""
            WOLFMQ_OOM_FLAGS=""
            ;;
        production)
            WOLFMQ_BROKER_XMS="${WOLFMQ_BROKER_XMS:-8g}"
            WOLFMQ_BROKER_XMX="${WOLFMQ_BROKER_XMX:-15g}"
            WOLFMQ_REGISTRY_XMS="${WOLFMQ_REGISTRY_XMS:-512m}"
            WOLFMQ_REGISTRY_XMX="${WOLFMQ_REGISTRY_XMX:-512m}"
            WOLFMQ_DIRECT_MEMORY="${WOLFMQ_DIRECT_MEMORY:-8g}"
            WOLFMQ_PRE_TOUCH="-XX:+AlwaysPreTouch"
            WOLFMQ_GC_FLAGS="-XX:G1HeapRegionSize=16m"
            WOLFMQ_PAUSE_FLAGS=""
            WOLFMQ_JIT_FLAGS="-XX:ReservedCodeCacheSize=256m"
            WOLFMQ_CONTAINER_FLAGS=""
            WOLFMQ_OOM_FLAGS="-XX:+ExitOnOutOfMemoryError -XX:+HeapDumpOnOutOfMemoryError"
            ;;
        *)
            error_exit "unknown environment: ${WOLFMQ_ENV}, valid: embedded, develop, production, docker, benchmark"
            ;;
    esac

    compose_heap_flags
    select_collector
}

# compose the absolute heap flags from the XMS/XMX values, unless the
# profile already set them (docker uses RAM percentages)
compose_heap_flags()
{
    if [ -z "$WOLFMQ_BROKER_HEAP" ]; then
        WOLFMQ_BROKER_HEAP="-Xms${WOLFMQ_BROKER_XMS} -Xmx${WOLFMQ_BROKER_XMX}"
    fi
    if [ -z "$WOLFMQ_REGISTRY_HEAP" ]; then
        WOLFMQ_REGISTRY_HEAP="-Xms${WOLFMQ_REGISTRY_XMS} -Xmx${WOLFMQ_REGISTRY_XMX}"
    fi
}

# select the garbage collector. GC_FLAGS carries the G1-only tuning
# (region size) and is dropped for zgc; PAUSE_FLAGS (MaxGCPauseMillis)
# is honored by both G1 and ZGC and survives the switch
# shellcheck disable=SC2034  # the profile outputs are consumed by the run scripts
select_collector()
{
    case "${WOLFMQ_GC}" in
        g1)
            WOLFMQ_COLLECTOR_FLAGS="-XX:+UseG1GC"
            ;;
        zgc)
            WOLFMQ_COLLECTOR_FLAGS="-XX:+UseZGC"
            WOLFMQ_GC_FLAGS=""
            ;;
        *)
            error_exit "unknown gc: ${WOLFMQ_GC}, valid: g1, zgc"
            ;;
    esac
}

#===========================================================================================
# logging and JVM launcher
#===========================================================================================
# log to $WOLFMQ_LOG_DIR/$WOLFMQ_LOG_NAME.log when conf/logback.xml exists,
# the console only shows WARN and ERROR, set WOLFMQ_CONSOLE_LEVEL to change it
use_logback_config()
{
    if [ -f "${WOLFMQ_HOME}/conf/logback.xml" ]; then
        JAVA_OPT="${JAVA_OPT} -DWOLFMQ_LOG_DIR=${WOLFMQ_LOG_DIR}"
        JAVA_OPT="${JAVA_OPT} -DWOLFMQ_LOG_NAME=${WOLFMQ_LOG_NAME:-wolfmq}"
        JAVA_OPT="${JAVA_OPT} -DWOLFMQ_LOG_LEVEL=${WOLFMQ_LOG_LEVEL:-INFO}"
        JAVA_OPT="${JAVA_OPT} -DWOLFMQ_CONSOLE_LEVEL=${WOLFMQ_CONSOLE_LEVEL:-WARN}"
        JAVA_OPT="${JAVA_OPT} -Dlogback.configurationFile=${WOLFMQ_HOME}/conf/logback.xml"
    fi
}

# run the main class given as first argument, this shell is replaced by the JVM
# so that signals (e.g. mqshutdown) reach the JVM directly
run_java()
{
    [ -d "$WOLFMQ_LOG_DIR" ] || mkdir -p "$WOLFMQ_LOG_DIR" || error_exit "Can not create log directory: ${WOLFMQ_LOG_DIR}"

    # the pid of this shell becomes the pid of the JVM after exec, mqshutdown
    # prefers the pid file and falls back to matching the process list
    echo $$ > "${WOLFMQ_LOG_DIR}/${WOLFMQ_LOG_NAME:-wolfmq}.pid" 2>/dev/null \
        || echo "WARN: can not write the pid file ${WOLFMQ_LOG_DIR}/${WOLFMQ_LOG_NAME:-wolfmq}.pid" >&2

    echo "$JAVA ${JAVA_OPT} ${JAVA_OPT_EXT} -cp ${CLASSPATH} $*"

    # JAVA_OPT / JAVA_OPT_EXT intentionally hold multiple JVM flags and must
    # word-split here; POSIX sh has no arrays, so quoting them would pass the
    # whole string as one argument and break the JVM
    # shellcheck disable=SC2086
    exec "$JAVA" ${JAVA_OPT} ${JAVA_OPT_EXT} -cp "${CLASSPATH}" "$@"
}

#===========================================================================================
# main — executed at source time, the run scripts then call apply_env_profile
#===========================================================================================
locate_java
init_runtime_paths
init_environment_selection
init_base_java_options
