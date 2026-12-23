#!/usr/bin/env bash
# 用 Edge 无头模式把 src/*.html 导出为同名 PNG（可复现图件）
set -u
DIR="$(cd "$(dirname "$0")" && pwd)"
EDGE="/c/Program Files (x86)/Microsoft/Edge/Application/msedge.exe"
declare -A HEIGHT=( [01_总体架构图]=700 [02_ER图]=700 [03_类图]=660 [04_业务流程图]=680 [05_数据流图]=690 [06_用例图]=680 [07_界面原型图]=680 )
for name in "${!HEIGHT[@]}"; do
    "$EDGE" --headless --disable-gpu --no-sandbox --hide-scrollbars \
        --window-size="1000,$(( ${HEIGHT[$name]} + 160 ))" \
        --screenshot="$(cygpath -w "$DIR/$name.png" 2>/dev/null || echo "$DIR/$name.png")" \
        "file:///$(echo "$DIR/src/$name.html" | sed 's|^/g/|G:/|')" >/dev/null 2>&1
    echo "$name.png"
done
