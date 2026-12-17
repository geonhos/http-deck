# http-deck

`.http` 파일 폴더를 읽어 그룹별로 보여 주고 실행하는 로컬 웹 도구입니다.
개발자가 폴더를 지정해 띄우면 QA가 브라우저에서 요청을 고르고 실행하고 결과를 기록합니다.
설계는 [docs/DESIGN.md](docs/DESIGN.md)에 있습니다.

## 준비

- 실행: Java 25 이상
- 빌드·테스트: JDK 25 이상. `build.sh`와 `test.sh`는 `JAVA_HOME`의 `javac`를 쓰고, 25보다 낮으면 멈춥니다.

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk   # 개발 Mac의 JDK 27
```

## 빌드와 테스트

```sh
./build.sh     # dist/httpdeck.jar 를 만듭니다
./test.sh      # 단위·통합 테스트를 모두 실행합니다 (build.sh 먼저)
```

외부 라이브러리, Gradle, Maven은 쓰지 않습니다. 테스트는 직접 만든 작은 러너(`src/test/java/httpdeck/testing`)로 돌립니다.
`./test.sh Json` 처럼 클래스 이름 일부를 주면 그 테스트만 실행합니다.

## 웹 UI로 쓰기 (`serve`)

```sh
java -jar dist/httpdeck.jar serve <폴더> [--port 7878] [--env <이름>] [--timeout <초>] [--no-open]
```

- `127.0.0.1`에서만 열립니다. `--no-open`이 없으면 브라우저를 엽니다.
- 위쪽 막대에서 환경을 고르고, 왼쪽 트리에서 체크한 요청(없으면 보이는 요청 모두)을 실행합니다.
- 태그·검색으로 거르고, 아래쪽 요약의 숫자를 누르면 그 상태의 요청만 봅니다.
- "실패만 다시 실행"은 실패·오류 요청과, 그 요청이 쓰는 `@capture` 변수를 만드는 앞 요청을 함께 실행합니다.
- 결과마다 QA 메모를 남길 수 있습니다. 입력을 멈추면 1초 뒤 저장됩니다.
- "실행 기록"에서 실행을 고르고 HTML 리포트를 내려받습니다.
- 키보드: 트리에서 ↑↓ 이동, ←→ 접기/펼치기, Space 체크, Enter 상세.

## 명령행으로 실행하기 (`run`)

```sh
java -jar dist/httpdeck.jar run <폴더> --env <이름> [--tag <태그>]... [--timeout <초>] [--report <file.html>]
```

`fail`이나 `error`가 하나라도 있으면 종료 코드 1, 아니면 0입니다(사용법 오류는 2).

## 예제

`examples/`에는 가짜 API(`examples/FakeApi.java`)용 `.http` 파일과 환경 파일이 있습니다. 통합 테스트도 같은 파일을 씁니다.

```sh
# 터미널 1: 가짜 API (포트 8089)
$JAVA_HOME/bin/java examples/FakeApi.java

# 터미널 2: UI
java -jar dist/httpdeck.jar serve examples --env dev

# 또는 명령행 실행
java -jar dist/httpdeck.jar run examples --env dev --tag smoke
```

가짜 API를 "고장" 상태로 바꾸면 일부 요청이 실패합니다. "회복" 상태로 돌리면 다시 통과합니다.

```sh
curl -X POST http://127.0.0.1:8089/admin/broken    # 고장
curl -X POST http://127.0.0.1:8089/admin/healthy   # 회복
```

`examples/broken.http`는 파싱 오류, `examples/missing-var.http`는 정의되지 않은 변수 예입니다.

## 파일과 문법 요약

- 환경: `<폴더>/http-client.env.json`, 비밀값은 `<폴더>/http-client.private.env.json` (JetBrains 형식).
  private 파일의 값은 화면, 실행 기록, 리포트에서 `***`로 가려집니다.
- 실행 기록: `<폴더>/.httpdeck/runs/<시작시각>-<id>.json`
- 전용 주석: `# @tag`, `# @expect`, `# @capture var = $.path`, `# @no-redirect`
- 검증 예: `status 2xx`, `header Content-Type contains json`, `json $.items size == 3`, `body contains "ok"`, `time < 500`
- `@expect`가 없으면 암묵 검증 `status < 400`을 씁니다.
- 응답 핸들러 스크립트(`> {% %}`)와 `>> 파일`은 실행하지 않고 경고만 보여 줍니다(요청은 실행합니다).
  `WEBSOCKET`, `GRPC`, `GRAPHQL` 요청과 파싱 오류가 있는 요청은 `skipped`입니다.
