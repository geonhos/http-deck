#!/bin/sh
# dist/httpdeck.jar 를 만듭니다. JAVA_HOME 의 JDK 25 이상이 필요합니다.
set -eu
cd "$(dirname "$0")"

if [ -z "${JAVA_HOME:-}" ]; then
  echo "오류: JAVA_HOME이 설정되지 않았습니다. JDK 25 이상을 지정하세요. 예: export JAVA_HOME=/opt/homebrew/opt/openjdk" >&2
  exit 1
fi
JAVAC="$JAVA_HOME/bin/javac"
JAR="$JAVA_HOME/bin/jar"
if [ ! -x "$JAVAC" ] || [ ! -x "$JAR" ]; then
  echo "오류: $JAVA_HOME 에 javac 또는 jar가 없습니다. JDK 25 이상을 지정하세요." >&2
  exit 1
fi
version=$("$JAVAC" -version 2>&1 | awk '{print $2}')
major=$(echo "$version" | sed 's/[^0-9].*//')
if [ "$major" = "1" ]; then major=$(echo "$version" | cut -d. -f2); fi
if [ -z "$major" ] || [ "$major" -lt 25 ]; then
  echo "오류: javac $version 은 지원하지 않습니다. JDK 25 이상이 필요합니다 (JAVA_HOME=$JAVA_HOME)." >&2
  exit 1
fi

rm -rf build/classes dist
mkdir -p build/classes dist
find src/main/java -name '*.java' > build/main-sources.txt
"$JAVAC" --release 25 -encoding UTF-8 -d build/classes @build/main-sources.txt
if [ -d src/main/resources ]; then
  cp -R src/main/resources/. build/classes/
fi
"$JAR" --create --file dist/httpdeck.jar --main-class httpdeck.cli.Main -C build/classes .
echo "빌드 완료: dist/httpdeck.jar"
