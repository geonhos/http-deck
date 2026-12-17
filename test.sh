#!/bin/sh
# Compiles the tests and the fake API, then runs every test with the self-written runner.
set -eu
cd "$(dirname "$0")"
. ./scripts/jdk.sh

if [ ! -f dist/httpdeck.jar ]; then
  ./build.sh
fi
rm -rf build/test-classes
mkdir -p build/test-classes
{ find src/test/java -name '*.java'; echo examples/fakeapi/FakeApi.java; } > build/test-sources.txt
"$JAVAC" --release 25 -encoding UTF-8 -cp dist/httpdeck.jar -d build/test-classes @build/test-sources.txt
"$JAVA" -cp "build/test-classes:dist/httpdeck.jar" \
  -Dhttpdeck.jar="$(pwd)/dist/httpdeck.jar" \
  -Dhttpdeck.examples="$(pwd)/examples" \
  httpdeck.testing.TestRunner "$@"
