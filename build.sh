#!/usr/bin/env bash
# http-deck 빌드: dist/httpdeck.jar 를 만듭니다.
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
JAR="$JAVA_HOME/bin/jar"
if [[ ! -x "$JAVAC" ]]; then echo "오류: $JAVAC 가 없습니다." >&2; exit 1; fi
ver=$("$JAVAC" -version 2>&1 | awk '{print $2}' | cut -d. -f1)
if [[ -z "$ver" || "$ver" -lt 25 ]]; then
  echo "오류: JDK 25 이상이 필요합니다. 현재 javac: $("$JAVAC" -version 2>&1)" >&2; exit 1
fi

rm -rf out/main dist
mkdir -p out/main dist
find src/main/java -name '*.java' > out/main-sources.txt
"$JAVAC" --release 25 -encoding UTF-8 -d out/main @out/main-sources.txt
cp -R src/main/resources/. out/main/
printf 'Main-Class: httpdeck.cli.Main\n' > out/manifest.txt
"$JAR" --create --file dist/httpdeck.jar --manifest out/manifest.txt -C out/main .
echo "빌드 완료: dist/httpdeck.jar"
