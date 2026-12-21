# http-deck

http-deck은 `.http` 파일에 적은 요청을 실행하고 응답을 검증하는 로컬 도구입니다.
웹 UI에서 요청을 골라 실행하거나, UI 없이 CLI로 실행합니다.

## 준비

- Java 25 이상이 필요합니다. `JAVA_HOME`이 JDK 25 이상을 가리켜야 합니다.
- 외부 라이브러리, Gradle, Maven은 쓰지 않습니다.

`dist/httpdeck.jar`를 만듭니다.

```sh
./build.sh
```

## 웹 UI로 실행

```sh
java -jar dist/httpdeck.jar serve <폴더> --env <환경>
```

- `<폴더>` 아래의 `.http` 파일을 모두 읽어 폴더 → 파일 → 요청 순서의 트리로 보여 줍니다.
- 서버는 `127.0.0.1:7878`에서만 열리고 브라우저를 자동으로 엽니다.

| 옵션 | 뜻 |
| --- | --- |
| `--port <번호>` | 포트를 바꿉니다. 기본값은 7878입니다. |
| `--env <이름>` | 처음 고를 환경입니다. UI에서도 바꿀 수 있습니다. |
| `--timeout <초>` | 요청 시간 초과입니다. 기본값은 30초입니다. |
| `--no-open` | 브라우저를 열지 않습니다. |

UI에서 할 수 있는 일:

- 체크박스로 요청, 파일, 폴더를 골라 실행합니다. 아무것도 고르지 않으면 보이는 요청을 모두 실행합니다.
- 검색창과 태그 필터로 요청을 좁힙니다. 태그는 여러 개를 고를 수 있고, 하나라도 맞으면 보입니다.
- 결과 패널에서 응답 코드, 헤더, 본문과 검증별 기대값·실제값을 봅니다.
- "실패만 다시 실행"으로 실패한 요청만 다시 실행합니다.
- "실행 기록"에서 이전 실행을 보고, 같은 환경의 직전 실행과 비교하고, 요청마다 메모를 남깁니다.
- "리포트 내려받기"로 HTML 리포트를 받습니다.
- `.http` 파일을 고친 뒤에는 "다시 읽기"를 누릅니다.

## UI 없이 실행

```sh
java -jar dist/httpdeck.jar run <폴더> [--env <환경>] [--profile <이름>] [--var <이름=값>]... [--tag <태그>]... [--timeout <초>] [--report <파일.html>]
```

- `--tag`는 여러 번 쓸 수 있습니다. 태그 중 하나라도 있는 요청을 실행합니다. 없으면 전체를 실행합니다.
- `--report`를 주면 HTML 리포트를 저장합니다.
- `--var <이름=값>`은 여러 번 쓸 수 있고, 그 값으로 변수를 덮어씁니다. 값은 가려지지 않습니다. 비밀값은 `http-client.private.env.json`에 두세요.
- `--profile <이름>`은 [실행 프로필](#실행-프로필)을 적용합니다.
- `fail`이나 `error`가 하나라도 있으면 종료 코드는 1입니다. `pass`와 `skipped`만 있으면 0입니다. CI에서 그대로 쓸 수 있습니다.

### 실행 프로필

자주 쓰는 실행 설정(환경, 범위, 변수 값)을 `<폴더>/httpdeck.profiles.json`에 이름을 붙여 저장합니다. 파일은 없어도 됩니다.

```json
{
  "member-dev": {
    "env": "dev",
    "include": ["member/", "order/create.http"],
    "exclude": ["member/slow.http"],
    "vars": { "baseUrl": "http://localhost:8080" }
  }
}
```

```sh
java -jar dist/httpdeck.jar run <폴더> --profile member-dev [--env <환경>] [--var <이름=값>]... [--tag <태그>]...
```

- 필드는 모두 선택입니다. `include`가 없거나 비어 있으면 모든 요청을 실행합니다.
- 경로는 `<폴더>` 기준이고 `/`로 씁니다. `/`로 끝나거나 폴더 이름이면 그 폴더 전체이고, 아니면 `.http` 파일입니다.
- `exclude`가 `include`보다 우선합니다. 요청은 트리 순서대로 실행합니다.
- 절대 경로, `..`, 폴더나 파일과 맞지 않는 경로, 문자열이 아닌 `vars` 값은 오류이며 종료 코드 2입니다.
- `--env`를 주면 프로필의 `env`보다 우선합니다. 둘 다 없으면 오류입니다.
- `--tag`는 프로필 범위 안에서 다시 좁힙니다. 태그끼리는 OR입니다.
- 변수는 `@capture`, `--var`, 프로필 `vars`, 파일 변수, private 환경, 공개 환경, private `$shared`, 공개 `$shared` 순서로 먼저 찾은 값을 씁니다.
- `vars`와 `--var` 값은 비밀값이 아니라서 가려지지 않습니다. 비밀값은 `http-client.private.env.json`에 두세요.
- 실행 기록의 범위에는 `프로필: member-dev`처럼 프로필 이름이 남습니다.

## `.http` 파일 작성

```http
@host = api.example.com

### 로그인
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

- 확장자가 `.http`인 파일만 읽습니다. `.rest`는 읽지 않습니다.
- `###`로 요청을 나눕니다. `###` 뒤의 글자가 요청 이름이고, `# @name x`가 있으면 그 이름을 씁니다.
- `#` 또는 `//`로 시작하는 줄은 주석입니다.
- 요청 줄은 `METHOD URL`입니다. 메서드가 없으면 `GET`입니다.
- 들여 쓴 줄이 `?` 또는 `&`로 시작하면 앞 URL에 이어 붙입니다.
- 요청 줄 다음부터 빈 줄 전까지가 헤더이고, 그 뒤가 본문입니다.
- 본문 줄이 `< ./path`이면 그 파일 내용을 본문으로 보냅니다. 경로는 `.http` 파일 기준입니다.
- `@name = value`는 그 파일 안에서만 쓰는 변수입니다.
- 동적 변수 `{{$uuid}}`, `{{$timestamp}}`, `{{$randomInt}}`를 쓸 수 있습니다.

### http-deck 전용 주석

| 주석 | 뜻 |
| --- | --- |
| `# @tag a b` | 태그를 붙입니다. 여러 줄에 나눠 써도 됩니다. |
| `# @expect ...` | 응답을 검증합니다. |
| `# @capture var = $.path` | 응답 JSON 값을 변수로 저장합니다. 같은 실행의 뒤 요청에서 씁니다. |
| `# @no-redirect` | 리다이렉트를 따라가지 않습니다. |

### 검증 `@expect`

```http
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
| `status` | 숫자 코드, `2xx` 같은 범위 |
| `header <이름>` | `exists`, `not exists`, `== v`, `contains v` |
| `json <경로>` | `exists`, `not exists`, `==`, `!=`, `>`, `<`, `>=`, `<=`, `contains`, `size ==` |
| `body` | `contains v` |
| `time` | `<`, `<=` (밀리초) |

- 헤더 이름은 대소문자를 가리지 않습니다.
- JSON 경로는 `$`, `.key`, `["key"]`, `[n]`만 씁니다.
- 값은 JSON 리터럴로 씁니다. 숫자, 따옴표 문자열, `true`, `false`, `null`입니다.
- `@expect`가 없는 요청은 `status < 400`이면 통과입니다.

### 결과 상태

| 상태 | 뜻 |
| --- | --- |
| `pass` | 모든 검증을 통과했습니다. |
| `fail` | 검증이 하나 이상 실패했습니다. |
| `error` | 응답을 받지 못했습니다. 연결 실패, 시간 초과, 정의되지 않은 변수가 해당합니다. |
| `skipped` | 파싱 오류나 지원하지 않는 문법 때문에 실행하지 않았습니다. |

### 지원하지 않는 문법

- 응답 핸들러 `> {% ... %}`와 `> script.js`는 실행하지 않고 경고만 보여 줍니다. 값 전달에는 `@capture`를 씁니다.
- 응답 저장 `>> file`은 무시하고 경고를 보여 줍니다.
- WebSocket, gRPC, GraphQL 전용 문법과 `$auth.token`은 지원하지 않습니다.
- 파싱 오류가 난 요청은 트리에 `파일:줄`과 함께 표시되고 실행되지 않습니다. 같은 파일의 다른 요청은 실행됩니다.

## 환경과 비밀값

`<폴더>`에 JetBrains HTTP Client와 같은 형식의 환경 파일을 둡니다.

`http-client.env.json`:

```json
{
  "$shared": { "email": "qa@example.com" },
  "dev": { "baseUrl": "http://localhost:8080" },
  "staging": { "baseUrl": "https://staging.example.com" }
}
```

`http-client.private.env.json`:

```json
{
  "dev": { "password": "..." },
  "staging": { "password": "..." }
}
```

- 변수는 `@capture`, `--var`, 프로필 `vars`, 파일 변수, private 환경, 공개 환경, `$shared` 순서로 먼저 찾은 값을 씁니다.
- private 파일의 값은 비밀값입니다. UI, 실행 기록, 리포트에는 `***`로 가려지고 실제 요청에만 쓰입니다.
- `http-client.private.env.json`은 저장소에 커밋하지 마세요.

## 실행 기록

- 실행 기록은 `<폴더>/.httpdeck/runs/<시작시각>-<id>.json`에 저장됩니다. `.httpdeck/`를 `.gitignore`에 넣어 두세요.
- 응답 본문은 256 KB까지 저장하고, 넘으면 잘렸다고 표시합니다.
- 실행마다 쿠키와 `@capture` 변수를 새로 시작합니다. 요청은 트리 순서대로 하나씩 실행합니다.
- HTML 리포트는 외부 파일 없이 혼자 열립니다.
