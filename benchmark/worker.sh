#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
repo="${MAVEN_LOCAL_REPO:-$HOME/.m2/repository}"
classpath="target/test-classes:target/classes:libs/PluginAPI.jar"
classpath+=":$repo/com/github/devidian/rw-plugin-oz-tools/0.42.0/rw-plugin-oz-tools-0.42.0.jar"
classpath+=":$repo/com/google/code/gson/gson/2.13.2/gson-2.13.2.jar"
classpath+=":$repo/org/xerial/sqlite-jdbc/3.36.0.3/sqlite-jdbc-3.36.0.3.jar"
out=$(mktemp -d)
"$JAVA_HOME/bin/javac" -cp "$classpath" -d "$out" benchmark/WorkerProbe.java
timeout 110 "$JAVA_HOME/bin/java" -Xmx192m --enable-native-access=ALL-UNNAMED -cp "$classpath:$out" de.omegazirkel.risingworld.maprenderer.WorkerProbe "$@"
