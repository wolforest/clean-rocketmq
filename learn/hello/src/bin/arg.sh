#!/bin/sh

# 演示位置参数 $@、$1、$# 与 shift 的行为
# 执行脚本：sh arg.sh a b c

echo "字面 \$@      : \$@"
echo "展开 \$@      : $@"
echo "第一个参数 \$1 : $1"
echo "参数个数 \$#   : $#"
echo

echo "--- shift（丢 1 个，其余前移）---"
shift
echo "展开 \$@      : $@"
echo "第一个参数 \$1 : $1"
echo "参数个数 \$#   : $#"
echo

echo "--- shift 2（再丢 2 个）---"
shift 2
echo "展开 \$@      : [$@]"
echo "参数个数 \$#   : $#"
