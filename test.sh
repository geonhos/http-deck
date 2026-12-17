#!/usr/bin/env bash
# http-deck 테스트: 직접 만든 테스트 러너로 모든 테스트를 실행합니다.
set -euo pipefail
cd "$(dirname "$0")"

if [[ -z "${JAVA_HOME:-}" ]]; then
  if [[ -x /opt/homebrew/opt/openjdk/bin/javac ]]; then
    JAVA_HOME=/opt/homebrew/opt/openjdk
  else
    echo "오류: JAVA_HOME 을 JDK 25 이상으로 설정하세요." >&2; exit 1
  fi
fi
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
ver=$("$JAVAC" -version 2>&1 | awk '{print $2}' | cut -d. -f1)
if [[ -z "$ver" || "$ver" -lt 25 ]]; then
  echo "오류: JDK 25 이상이 필요합니다. 현재 javac: $("$JAVAC" -version 2>&1)" >&2; exit 1
fi

if [[ ! -f dist/httpdeck.jar ]]; then
  echo "dist/httpdeck.jar 가 없습니다. 먼저 ./build.sh 를 실행하세요." >&2; exit 1
fi

rm -rf out/test
mkdir -p out/test
{ find src/test/java -name '*.java'; echo examples/FakeApi.java; } > out/test-sources.txt
"$JAVAC" --release 25 -encoding UTF-8 -cp dist/httpdeck.jar -d out/test @out/test-sources.txt
"$JAVA" -cp "dist/httpdeck.jar:out/test" httpdeck.testing.TestRunner out/test "$@"
