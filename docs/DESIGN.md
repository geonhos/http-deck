# http-deck 설계

http-deck은 `.http` 파일 폴더를 읽어 그룹별로 보여 주고 실행하는 로컬 웹 도구입니다.
개발자가 폴더를 지정해 띄우면 QA가 브라우저에서 요청을 고르고 실행하고 결과를 기록합니다.

## 1. 확정된 결정

| 항목 | 결정 |
| --- | --- |
| 제공 형태 | 로컬 웹 UI |
| `.http` 문법 | JetBrains HTTP Client의 부분 집합 |
| 그룹 기준 | 폴더/파일 트리 + 주석 태그 |
| 테스트 범위 | 실행 + 검증 + 결과 기록 |
| 기술 스택 | Java 25 단일 jar, 외부 라이브러리 없음 |
| 검증 방식 | 선언형 주석 `# @expect` |
| 결과 저장 | 로컬 JSON 파일 + HTML 리포트 내보내기 |
| 환경·비밀값 | `http-client.env.json` + `http-client.private.env.json` |

Node.js, Python, Go는 사용할 수 없습니다.
그래서 서버, UI, 빌드, 테스트를 모두 JDK만으로 만듭니다.

## 2. 실행 방법

```
java -jar httpdeck.jar serve <dir> [--port 7878] [--env <name>] [--timeout <초>] [--no-open]
java -jar httpdeck.jar run <dir> --env <name> [--tag <tag>]... [--timeout <초>] [--report <file.html>]
```

- `serve`: `127.0.0.1`에서만 웹 서버를 엽니다. `--no-open`이 없으면 브라우저를 엽니다.
- `run`: UI 없이 실행하고 결과를 저장합니다.
- `run`의 종료 코드: `fail`이나 `error`가 하나라도 있으면 1입니다. `pass`와 `skipped`만 있으면 0입니다.

## 3. 제약

- 런타임은 Java 25입니다. `javac --release 25`로 컴파일합니다.
- QA PC에는 Java 25가 항상 있다고 가정합니다. 설치 안내와 번들 JRE는 만들지 않습니다.
- 빌드에는 JDK 25 이상이 필요합니다. 개발 Mac에는 JDK 27(`/opt/homebrew/opt/openjdk`)이 있습니다.
- `build.sh`와 `test.sh`는 `JAVA_HOME`의 `javac`를 씁니다. 버전이 25보다 낮으면 오류 메시지를 내고 멈춥니다.
- 외부 라이브러리를 쓰지 않습니다. Gradle과 Maven도 쓰지 않습니다.
- 빌드는 `build.sh`가 `javac`와 `jar`로 합니다. 결과물은 `dist/httpdeck.jar` 하나입니다.
- 테스트는 `test.sh`가 실행합니다. JUnit 대신 직접 만든 작은 테스트 러너를 씁니다.
- JSON 파서와 JSON 직렬화는 직접 구현합니다.
- 웹 UI는 빌드 단계가 없는 HTML, CSS, JavaScript 파일입니다. jar 리소스에 넣습니다.
- UI는 외부 네트워크 요청을 하지 않습니다. CDN과 외부 폰트를 쓰지 않습니다.

## 4. 구조

```
.http 폴더 → parser → grouper → runner → asserter → store → web UI / 리포트
                 ↑
                env
```

| 패키지 | 역할 |
| --- | --- |
| `httpdeck.cli` | 명령행 인자를 읽고 `serve`, `run`을 시작합니다. |
| `httpdeck.json` | JSON 파싱, 직렬화, JSONPath 부분 집합 |
| `httpdeck.parse` | `.http` 파일을 요청 목록으로 바꿉니다. |
| `httpdeck.env` | 환경 파일을 읽고 `{{변수}}`를 치환합니다. |
| `httpdeck.group` | 폴더/파일 트리와 태그 색인을 만듭니다. |
| `httpdeck.run` | 요청을 순서대로 보내고 응답을 모읍니다. |
| `httpdeck.assertion` | `@expect`를 해석하고 판정합니다. |
| `httpdeck.store` | 실행 기록을 저장하고 HTML 리포트를 만듭니다. |
| `httpdeck.web` | JDK `HttpServer`로 API와 정적 파일을 제공합니다. |

## 5. `.http` 문법

### 5.1 지원하는 문법

```
@host = api.example.com

### 로그인 성공
# @name login
# @tag smoke auth
# @expect status 200
# @expect json $.token exists
# @capture token = $.token
POST https://{{host}}/auth/login
Content-Type: application/json

{"email": "{{email}}", "password": "{{password}}"}

### 내 정보 조회
# @tag smoke
GET https://{{host}}/me
Authorization: Bearer {{token}}
```

- 대상 파일: 확장자가 `.http`인 파일입니다. `.rest` 파일은 읽지 않습니다.
- 요청 구분: `###`로 시작하는 줄입니다. 그 뒤의 글자는 요청 이름입니다.
- 이름: `# @name x`, `###` 뒤 글자, `<파일명>#<순번>` 순서로 먼저 있는 값을 씁니다.
- 주석: `#` 또는 `//`로 시작하는 줄입니다.
- 요청 줄: `METHOD URL [HTTP/버전]`입니다. 메서드가 없으면 `GET`입니다.
- URL 이어 쓰기: 들여 쓴 줄이 `?` 또는 `&`로 시작하면 앞 URL에 붙입니다.
- 헤더: 요청 줄 다음부터 빈 줄 전까지입니다.
- 본문: 빈 줄 다음부터 다음 `###` 전까지입니다. 끝의 빈 줄은 지웁니다.
- 파일 본문: 본문 줄이 `< ./path`이면 그 파일 내용을 본문으로 씁니다. 경로는 `.http` 파일 기준입니다.
- 파일 변수: `@name = value` 줄은 그 파일 안에서만 쓰는 변수입니다.
- 동적 변수: `{{$uuid}}`, `{{$timestamp}}`, `{{$randomInt}}`를 지원합니다.

### 5.2 http-deck 전용 주석

| 주석 | 뜻 |
| --- | --- |
| `# @tag a b` | 태그를 붙입니다. 여러 줄에 나눠 써도 됩니다. |
| `# @expect ...` | 응답 검증입니다. 6장에 문법이 있습니다. |
| `# @capture var = $.path` | 응답 JSON 값을 같은 실행의 변수로 저장합니다. |
| `# @no-redirect` | 리다이렉트를 따라가지 않습니다. |

`@capture`는 JetBrains 응답 핸들러 스크립트의 `client.global.set`을 대신합니다.

### 5.3 지원하지 않는 문법

- 응답 핸들러 `> {% ... %}`와 `> script.js`: 실행하지 않습니다. UI에 "미지원 스크립트" 경고를 보여 줍니다.
- 응답 저장 `>> file`: 무시하고 경고를 보여 줍니다.
- WebSocket, gRPC, GraphQL 전용 문법, `$auth.token`: 지원하지 않습니다.

### 5.4 파싱 오류

- 파싱 오류가 있어도 서버를 멈추지 않습니다.
- 오류는 `파일:줄`과 함께 트리에 표시합니다. 해당 요청은 실행할 수 없습니다.

## 6. 검증 `@expect`

```
# @expect status 200
# @expect status 2xx
# @expect header Content-Type contains json
# @expect header X-Request-Id exists
# @expect json $.items[0].id == 10
# @expect json $.items size == 3
# @expect json $.name != "admin"
# @expect body contains "ok"
# @expect time < 500
```

| 대상 | 연산자 |
| --- | --- |
| `status` | 숫자 코드, `Nxx` 범위 |
| `header <이름>` | `exists`, `not exists`, `== v`, `contains v` |
| `json <경로>` | `exists`, `not exists`, `==`, `!=`, `>`, `<`, `>=`, `<=`, `contains`, `size ==` |
| `body` | `contains v` |
| `time` | `<`, `<=` (밀리초) |

- 헤더 이름은 대소문자를 구분하지 않습니다.
- JSONPath는 `$`, `.key`, `["key"]`, `[n]`만 지원합니다.
- 값은 JSON 리터럴입니다. 숫자, 따옴표 문자열, `true`, `false`, `null`을 씁니다.
- `@expect`가 없는 요청은 암묵 검증 `status < 400`을 씁니다. UI에는 "암묵 검증"으로 표시합니다.
- 각 검증 결과에는 기대값과 실제값을 함께 기록합니다.

### 6.1 요청 결과 상태

| 상태 | 뜻 |
| --- | --- |
| `pass` | 모든 검증을 통과했습니다. |
| `fail` | 검증이 하나 이상 실패했습니다. |
| `error` | 응답을 받지 못했습니다. 연결 실패, 시간 초과, 변수 누락이 해당합니다. |
| `skipped` | 파싱 오류나 미지원 문법 때문에 실행하지 않았습니다. |

## 7. 환경과 비밀값

- `<dir>/http-client.env.json`과 `<dir>/http-client.private.env.json`을 읽습니다.
- 형식은 JetBrains와 같습니다. `{"dev": {"baseUrl": "..."}, "$shared": {...}}`입니다.
- 변수 우선순위는 높은 순서로 `@capture`, 파일 변수, private 환경, 공개 환경, `$shared`입니다.
- private 파일에서 온 값은 비밀값입니다.
- 비밀값은 UI, 실행 기록, 리포트에 `***`로 가립니다. 실제 요청에만 씁니다.
- 정의되지 않은 변수가 있으면 요청을 보내지 않고 `error`로 기록합니다.
- 앞 요청의 `@capture`가 실패해 변수가 없을 때도 같은 규칙으로 `error`입니다.

## 8. 그룹화와 실행

- 트리는 폴더 → 파일 → 요청 순서입니다. 폴더와 파일은 이름순, 요청은 파일 안의 순서입니다.
- 태그 필터는 여러 개를 고를 수 있습니다. 태그 중 하나라도 있으면 포함합니다(OR).
- 실행 단위: 요청 하나, 파일, 폴더, 태그 필터 결과, 전체
- 실행은 트리 순서대로 하나씩 합니다. `@capture`가 앞 요청 결과에 의존하기 때문입니다.
- 실행 하나마다 쿠키 저장소와 `@capture` 변수를 새로 만듭니다.
- 요청 시간 초과는 기본 30초입니다. `--timeout`으로 바꿉니다.
- UI의 "다시 읽기" 버튼은 폴더를 다시 읽습니다.

## 9. 결과 기록

- 실행 기록은 `<dir>/.httpdeck/runs/<시작시각>-<id>.json`에 저장합니다.
- 실행 기록 내용
  - 실행 정보: 환경, 선택 범위, 시작 시각, 걸린 시간, 상태별 개수
  - 요청마다: 이름, 파일, 줄, 치환된 메서드·URL·헤더·본문, 응답 코드, 응답 헤더, 응답 본문, 걸린 시간, 검증 결과, 상태
  - QA 메모: 요청 결과마다 자유 텍스트
- 응답 본문은 256 KB까지 저장합니다. 넘으면 자르고 잘렸다고 표시합니다.
- HTML 리포트는 외부 파일 없이 열리는 단일 파일입니다.

## 10. 웹 UI

- 왼쪽: 환경 선택, 태그 필터, 폴더/파일/요청 트리, 마지막 결과 상태 색
- 가운데: 요청 원문, 치환 미리보기(비밀값 가림), 검증 목록, 경고
- 오른쪽: 응답 코드, 헤더, 본문, 검증별 기대값과 실제값, QA 메모 입력
- 위: 선택 범위 실행 버튼, 다시 읽기 버튼, 실행 기록 링크
- 실행 기록 화면: 기록 목록, 기록 열기, 리포트 내려받기
- 실행 중에는 진행 상황을 보여 줍니다. 클라이언트가 1초마다 상태를 가져옵니다.

### 10.1 API

| 메서드와 경로 | 뜻 |
| --- | --- |
| `GET /api/tree` | 트리, 태그 목록, 파싱 오류 |
| `GET /api/envs` | 환경 이름 목록 |
| `GET /api/requests/{id}?env=` | 요청 원문과 치환 미리보기 |
| `POST /api/reload` | 폴더를 다시 읽습니다. |
| `POST /api/runs` | `{env, selection}`으로 실행을 시작하고 `runId`를 돌려줍니다. |
| `GET /api/runs` | 실행 기록 목록 |
| `GET /api/runs/{id}` | 실행 기록과 진행 상태 |
| `PUT /api/runs/{id}/results/{index}/note` | QA 메모 저장 |
| `GET /api/runs/{id}/report` | HTML 리포트 |

요청 id는 `<상대경로>#<순번>`입니다.

## 11. 테스트

- 단위 테스트: JSON, 파서, 변수 치환, 검증, 비밀값 가림
- 통합 테스트: JDK `HttpServer`로 가짜 API를 띄우고 `run` 명령을 실행합니다.
- 예제: `examples/`에 가짜 API용 `.http` 파일과 환경 파일을 둡니다.
- `./build.sh && ./test.sh`가 성공해야 합니다.

## 12. 완료 기준

1. `./build.sh`가 `dist/httpdeck.jar`를 만듭니다.
2. `./test.sh`가 모두 통과합니다.
3. `serve examples`로 연 UI에서 트리, 태그 필터, 환경 선택이 동작합니다.
4. 요청 하나, 파일, 폴더, 태그, 전체 단위로 실행할 수 있습니다.
5. `@capture`로 받은 토큰을 다음 요청에서 씁니다.
6. 6장의 모든 `@expect` 형식이 판정되고 기대값과 실제값이 보입니다.
7. 비밀값이 UI, 실행 기록 JSON, 리포트 어디에도 평문으로 남지 않습니다.
8. 파싱 오류 파일이 있어도 나머지 요청은 실행됩니다.
9. 실행 기록이 `.httpdeck/runs/`에 남고 QA 메모가 저장됩니다.
10. HTML 리포트가 네트워크 없이 열립니다.
11. `run` 명령이 실패 시 종료 코드 1을 돌려줍니다.

## 13. 범위 밖

- 호스팅, 로그인, 여러 사용자 동시 사용
- JavaScript 응답 핸들러 실행
- WebSocket, gRPC, GraphQL 전용 기능
- 요청 편집 UI(파일 편집은 에디터에서 합니다)
- 병렬 실행
