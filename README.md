# http-deck

`.http` 파일 폴더를 읽어 그룹별로 보여 주고 실행하는 로컬 웹 도구입니다.
개발자가 폴더를 지정해 띄우면 QA가 브라우저에서 요청을 고르고 실행하고 결과를 기록합니다.
설계는 [docs/DESIGN.md](docs/DESIGN.md)에 있습니다.

## 준비

- 실행: Java 25 이상
- 빌드: JDK 25 이상. `JAVA_HOME`을 JDK 경로로 지정합니다. 외부 라이브러리, Gradle, Maven은 쓰지 않습니다.

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk   # 개발 Mac의 JDK 27
```

`JAVA_HOME`의 `javac`가 25보다 낮으면 `build.sh`와 `test.sh`는 오류를 내고 멈춥니다.

## 빌드와 테스트

```sh
./build.sh   # dist/httpdeck.jar를 만듭니다
./test.sh    # 단위 테스트와 통합 테스트를 모두 실행합니다
```

`./test.sh JsonTest`처럼 이름 일부를 주면 그 테스트만 실행합니다.
통합 테스트는 가짜 API를 띄우고 `examples/`를 임시 폴더에 복사해 실제 jar로 `run`과 `serve`를 실행합니다.

## 실행

```sh
java -jar dist/httpdeck.jar serve <폴더> [--port 7878] [--env <이름>] [--timeout <초>] [--no-open]
java -jar dist/httpdeck.jar run <폴더> --env <이름> [--tag <태그>]... [--timeout <초>] [--report <파일.html>]
```

- `serve`: `127.0.0.1`에서 웹 UI를 엽니다. `--no-open`이 없으면 브라우저도 엽니다.
- `run`: UI 없이 실행합니다. 실패나 오류가 하나라도 있으면 종료 코드 1, 모두 통과(또는 건너뜀)면 0입니다.
- 실행 기록은 `<폴더>/.httpdeck/runs/`에 JSON으로 남습니다.

## 예제 따라 하기

`examples/`에는 가짜 API용 `.http` 파일과 환경 파일이 있습니다. 가짜 API를 먼저 띄웁니다.

```sh
# 터미널 1: 가짜 API (127.0.0.1:18080)
$JAVA_HOME/bin/java examples/fakeapi/FakeApi.java
# 고장 상태로 시작하려면 --broken

# 터미널 2: 웹 UI
$JAVA_HOME/bin/java -jar dist/httpdeck.jar serve examples --env dev

# 또는 UI 없이
$JAVA_HOME/bin/java -jar dist/httpdeck.jar run examples --env dev --tag smoke     # 종료 코드 0
$JAVA_HOME/bin/java -jar dist/httpdeck.jar run examples --env dev --tag regression-demo  # 종료 코드 1
```

가짜 API의 "고장/회복" 상태는 실행 중에 바꿀 수 있습니다. 고장 상태에서는 `orders` 태그 요청이 실패합니다.

```sh
curl -X POST 'http://127.0.0.1:18080/__admin/mode?broken=true'    # 고장
curl -X POST 'http://127.0.0.1:18080/__admin/mode?broken=false'   # 회복
```

| 예제 | 보여 주는 것 |
| --- | --- |
| `auth/login.http` | 태그 `smoke`, `@capture`로 받은 토큰을 다음 요청에서 사용 |
| `catalog/items.http` | 6장의 모든 `@expect` 형식, 일부러 실패하는 요청, 느린 요청, 암묵 검증 |
| `orders/orders.http` | 고장/회복에 따라 바뀌는 요청, `< ./order.json` 파일 본문, 비밀값 헤더 |
| `misc/echo.http` | 응답에 돌아온 비밀값 가림, 리다이렉트, 쿠키, 미지원 응답 핸들러 경고 |
| `misc/broken.http` | 파싱 오류. 같은 파일의 정상 요청은 실행됨 |
| `misc/missing-var.http` | 정의되지 않은 변수 |
| `misc/unsupported.http` | 미지원 문법(`WEBSOCKET`) |

## 환경과 비밀값

- `<폴더>/http-client.env.json`: 공개 환경 변수 (JetBrains 형식, `$shared` 지원)
- `<폴더>/http-client.private.env.json`: 비밀값. UI, 실행 기록, 리포트에는 `***`로 가려지고 실제 요청에만 쓰입니다.
- 변수 우선순위: `@capture` > 파일 변수(`@name = value`) > private 환경 > 공개 환경 > `$shared`

예제의 private 파일에는 가짜 API용 값만 들어 있습니다. 실제 프로젝트에서는 private 파일을 저장소에 올리지 마세요.

## 설계와 다르게 정한 세부 사항

- 응답 핸들러(`> {% %}`, `> file.js`)나 응답 저장(`>> file`)이 있는 요청은 실행하되 그 부분만 무시하고 경고를 보여 줍니다. `WEBSOCKET`, `GRPC`, `GRAPHQL` 요청과 `$auth.token`을 쓰는 요청은 `skipped`입니다.
- JDK HTTP 클라이언트가 직접 정하는 헤더(`Host`, `Content-Length`, `Connection`, `Expect`, `Upgrade`)는 보내지 않고 경고를 남깁니다.
- "직전 실행과 비교"는 요청마다 같은 환경의 가장 최근 이전 결과(통과·실패·오류)와 비교합니다. 일부만 다시 실행한 경우에도 그 요청의 마지막 결과와 비교됩니다.
