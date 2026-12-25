#!/usr/bin/env bash
set -euo pipefail

root=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)
pngj=${1:?Pass the path to the benchmark-only PNGJ 2.1.0 jar}
external=${2:-}
jdk=${JAVA_HOME:+$JAVA_HOME/bin/}
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
pkg=de/omegazirkel/risingworld/maprenderer/render

"${jdk}javac" --release 25 -cp "$pngj" -d "$work" "$root/src/$pkg/"*.java "$root/benchmark/RenderBenchmark.java"
"${jdk}java" -Djava.awt.headless=true -Xms256m -Xmx256m -cp "$work:$pngj" \
    de.omegazirkel.risingworld.maprenderer.render.RenderBenchmark "$work/world" "$work/sources"

if [[ -n "$external" ]]; then
    external=$(cd -- "$external" && pwd)
    mkdir -- "$work/external"
    printf '{"type":"module"}\n' > "$work/package.json"
    ln -s -- "$external/node_modules" "$work/node_modules"
    (
        cd -- "$external"
        node node_modules/typescript/bin/tsc --outDir "$work/external"
    )
    node "$root/benchmark/verify-external.mjs" "$work/external" "$work/sources" "$work/world" "$work/reference"
fi
