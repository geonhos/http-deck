# Shared by build.sh and test.sh: pick the JDK from JAVA_HOME and require version 25 or newer.
if [ -z "${JAVA_HOME:-}" ]; then
  if [ -x /opt/homebrew/opt/openjdk/bin/javac ]; then
    JAVA_HOME=/opt/homebrew/opt/openjdk
    echo "참고: JAVA_HOME이 없어 $JAVA_HOME 을 씁니다." >&2
  else
    echo "오류: JAVA_HOME을 JDK 25 이상 경로로 지정하세요." >&2
    exit 1
  fi
fi
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"
JAR="$JAVA_HOME/bin/jar"
if [ ! -x "$JAVAC" ]; then
  echo "오류: $JAVAC 를 찾을 수 없습니다. JAVA_HOME을 JDK 25 이상 경로로 지정하세요." >&2
  exit 1
fi
JAVAC_VERSION=$("$JAVAC" -version 2>&1 | awk '{print $2}')
JAVAC_MAJOR=$(echo "$JAVAC_VERSION" | sed 's/[^0-9].*//')
if [ "$JAVAC_MAJOR" = "1" ]; then
  JAVAC_MAJOR=$(echo "$JAVAC_VERSION" | cut -d. -f2)
fi
case "$JAVAC_MAJOR" in
  ''|*[!0-9]*) echo "오류: javac 버전을 읽을 수 없습니다: $JAVAC_VERSION" >&2; exit 1 ;;
esac
if [ "$JAVAC_MAJOR" -lt 25 ]; then
  echo "오류: JDK 25 이상이 필요합니다. 지금 javac 버전은 $JAVAC_VERSION 입니다 (JAVA_HOME=$JAVA_HOME)." >&2
  exit 1
fi
export JAVA_HOME
