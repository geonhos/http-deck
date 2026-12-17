#!/bin/sh
# 빌드한 뒤 단위 테스트와 통합 테스트를 실행합니다.
set -eu
cd "$(dirname "$0")"

./build.sh

rm -rf build/test-classes
mkdir -p build/test-classes
{ find src/test/java -name '*.java'; echo examples/FakeApi.java; } > build/test-sources.txt
"$JAVA_HOME/bin/javac" --release 25 -encoding UTF-8 -cp dist/httpdeck.jar -d build/test-classes @build/test-sources.txt

exec "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 \
  -Dhttpdeck.jar=dist/httpdeck.jar -Dhttpdeck.examples=examples \
  -cp dist/httpdeck.jar:build/test-classes httpdeck.testing.TestRunner build/test-classes
