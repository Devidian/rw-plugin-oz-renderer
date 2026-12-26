#!/usr/bin/env bash
set -euo pipefail
jar=dist/OZMapRenderer/OZMapRenderer.jar
jar tf "$jar" > target/template-contents.txt
if grep -E '^de/omegazirkel/risingworld/(tools/|OZTools)|^net/(jiw|risingworld)/' target/template-contents.txt; then
    echo "Unexpected provider or server classes" >&2
    exit 1
fi
java -Xverify:all -cp "$jar:libs/PluginAPI.jar:target/test-classes" StandaloneSmoke
awk '/^```java$/ {copy=1; next} /^```$/ {copy=0} copy' docs/optional-oz.md > target/Example.java
grep -q 'class Example' target/Example.java
javac --release 25 -cp "$jar:libs/PluginAPI.jar" -d target/test-classes target/Example.java

# A relocated Gson descriptor cannot link to the shared Tools API at runtime.
publication=$(javap -p -c -classpath "$jar" de.omegazirkel.risingworld.maprenderer.integration.ManagerPublication)
grep -Fq 'MapSetupBridge.publishSample:(Ljava/lang/String;Ljava/lang/String;)Z' <<< "$publication"
if grep -E '(OZTools|MapSetupBridge)\.[^ ]+.*internal/gson/' <<< "$publication"; then
    echo "Renderer Gson leaked across the Tools API" >&2
    exit 1
fi
