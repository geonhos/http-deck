# http-deck

http-deck은 로컬에서 `.http` 파일 기반 테스트 환경을 구축하는 도구입니다.
업무에서 사용할 목적으로 만들었습니다.
설계는 [docs/DESIGN.md](docs/DESIGN.md)에 있습니다.

## 준비

- 실행: Java 25 이상이 필요합니다.
- 빌드와 테스트: JDK 25 이상이 필요하고 `JAVA_HOME`이 그 JDK를 가리켜야 합니다.
- 외부 라이브러리, Gradle, Maven은 쓰지 않습니다.

개발 Mac에서는 PATH의 `java`가 17이므로 `JAVA_HOME`을 먼저 지정해야 합니다.

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk
```

## 빌드와 테스트

```sh
./build.sh   # dist/httpdeck.jar를 만듭니다.
./test.sh    # 빌드 후 단위 테스트와 통합 테스트를 모두 실행합니다.
```

`JAVA_HOME`의 `javac`가 25보다 낮으면 두 스크립트 모두 오류를 내고 멈춥니다.

## 예제 실행

`examples/`에는 가짜 API와 그 API용 `.http` 파일, 환경 파일이 있습니다.
먼저 가짜 API를 8089 포트로 띄웁니다.

```sh
$JAVA_HOME/bin/java examples/FakeApi.java 8089
```

다른 터미널에서 웹 UI를 엽니다.

```sh
$JAVA_HOME/bin/java -jar dist/httpdeck.jar serve examples --env dev
```

- 서버는 `127.0.0.1:7878`에서만 열립니다. 포트는 `--port`로 바꿉니다.
- `--no-open`을 주면 브라우저를 열지 않습니다.
- 요청 시간 초과는 기본 30초입니다. `--timeout <초>`로 바꿉니다.

가짜 API를 "고장" 상태로 바꾸면 `/items`와 `/me`는 500을, `/health`는 503을 돌려줍니다.
`examples/admin/state.http`의 요청으로 고장과 회복을 바꿀 수 있습니다.

## UI 없이 실행

```sh
$JAVA_HOME/bin/java -jar dist/httpdeck.jar run examples --env dev --tag smoke --report report.html
```

- `--tag`는 여러 번 쓸 수 있습니다. 태그 중 하나라도 있는 요청을 실행합니다.
- `fail`이나 `error`가 하나라도 있으면 종료 코드는 1입니다. `pass`와 `skipped`만 있으면 0입니다.
- 예제 전체를 실행하면 일부러 실패하는 요청이 있으므로 종료 코드는 1입니다.

## 결과와 비밀값

- 실행 기록은 `<폴더>/.httpdeck/runs/<시작시각>-<id>.json`에 저장됩니다.
- `http-client.private.env.json`의 값은 비밀값입니다. UI, 실행 기록, 리포트에는 `***`로 가려집니다.
- HTML 리포트는 UI의 실행 기록 화면이나 `run --report`로 받습니다. 외부 파일 없이 열립니다.
