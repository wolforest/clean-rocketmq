#!/bin/sh
# distribution/bin 脚本测试入口：
#   L1 静态：sh -n + shellcheck（过滤已知接受项）
#   L2/L3 单元+契约：bats（沙箱 + fake pgrep/ps/kill/java，零真实 JVM）
#   L4 集成：integration.bats（gated，设 WOLFMQ_DIST_DIR 才跑）

cd "$(dirname "$0")/../.." || exit 1

status=0

echo "== L1 sh -n =="
for f in \
    distribution/bin/mqbroker distribution/bin/mqregistry \
    distribution/bin/mqstart distribution/bin/mqshutdown \
    distribution/bin/lib/*.sh distribution/bin/utils/*.sh
do
    sh -n "$f" || status=1
done

echo "== L1 shellcheck（过滤已知接受项 SC2046/SC2034/SC2031/SC2030/SC1091/SC3045）=="
if command -v shellcheck >/dev/null 2>&1; then
    out=$(shellcheck -S warning \
        distribution/bin/mqbroker distribution/bin/mqregistry \
        distribution/bin/mqstart distribution/bin/mqshutdown \
        distribution/bin/lib/*.sh distribution/bin/utils/*.sh 2>&1 \
        | grep -vE "SC2046|SC2034|SC2031|SC2030|SC1091|SC3045" || true)
    if [ -n "$out" ]; then
        echo "$out"
        status=1
    fi
else
    echo "shellcheck 未安装，跳过"
fi

echo "== L2/L3 bats =="
if command -v bats >/dev/null 2>&1; then
    bats distribution/bin-test || status=1
else
    echo "bats 未安装（brew install bats-core），跳过"
fi

echo "== L4 集成 =="
if [ -n "${WOLFMQ_DIST_DIR:-}" ] && command -v bats >/dev/null 2>&1; then
    bats distribution/bin-test/integration.bats || status=1
else
    echo "integration.bats 跳过（未设 WOLFMQ_DIST_DIR）"
fi

if [ "$status" -eq 0 ]; then
    echo "ALL PASS"
else
    echo "FAILED"
fi
exit "$status"
