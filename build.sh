#!/bin/sh
# Builds dist/httpdeck.jar with javac --release 25 and jar. No external libraries.
set -eu
cd "$(dirname "$0")"
. ./scripts/jdk.sh

rm -rf build/classes
mkdir -p build/classes dist
find src/main/java -name '*.java' > build/main-sources.txt
"$JAVAC" --release 25 -encoding UTF-8 -Xlint:all,-serial -d build/classes @build/main-sources.txt
cp -R src/main/resources/. build/classes/
rm -f dist/httpdeck.jar
"$JAR" --create --file dist/httpdeck.jar --main-class httpdeck.cli.Main -C build/classes .
echo "만들었습니다: dist/httpdeck.jar"
