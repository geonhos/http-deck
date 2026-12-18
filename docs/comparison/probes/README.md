# http-deck 결함 프로브 키트

코드 리뷰에서 찾은 결함 9개(D1~D9)와 대조 프로브 1개(D10)를 세 구현에 똑같이 확인하는 키트입니다.
`.http` 파일과 환경 파일은 `docs/DESIGN.md`의 문법만 씁니다.
어느 한 구현의 확장 문법은 쓰지 않습니다.

## 구성

| 파일 | 내용 |
| --- | --- |
| `ProbeApi.java` | 가짜 API. JDK `HttpServer`만 씁니다. 고장/회복 상태를 바꿀 수 있습니다. |
| `LeakScan.java` | 비밀값 유출 검사기. 이스케이프를 풀고 나서 비밀값을 찾습니다. |
| `http-client.env.json` | 공개 환경 `probe`. `baseUrl`과 `auth`(`Bearer {{token}}`)가 있습니다. |
| `http-client.private.env.json` | 비밀 환경 `probe`. 비밀값 4개가 있습니다. |
| `d1.http`, `d1x.http`, `d2.http`, `d3.http`, `d4.http`, `d4c.http`, `d5a.http`, `d5b.http`, `d6.http`, `d8.http`, `d9a.http`, `d9b.http`, `d10.http` | 결함마다 파일 하나, 태그는 파일 이름과 같습니다. D7은 대상이 아니라서 없습니다. |

비밀값은 다음 4개입니다.

| 변수 | 값 | 쓰는 프로브 |
| --- | --- | --- |
| `slashSecret` | `a/b-secret` | D1 |
| `umlautSecret` | `pässwörd` | D1, D1x, D6 |
| `ampSecret` | `p&ss+w'rd` | D5a, D5b, D8 |
| `plainSecret` | `plain-s3cret-10` | D10, D9 |

각 요청은 본문 `{"s": "{{비밀변수}}"}`로 비밀값을 보냅니다.
쓴 비밀값만 가리는 구현도 같은 조건으로 확인하기 위해서입니다.
비ASCII 비밀값은 헤더에 넣지 않습니다.
Java `HttpClient`가 비ASCII 헤더 값을 거부하면 요청이 `error`가 되어 응답 유출을 확인할 수 없기 때문입니다.

## 준비

JDK 25 이상이 필요합니다. 이 Mac의 기본 `java`는 17이므로 절대 경로로 실행해야 합니다.

```
J=/opt/homebrew/opt/openjdk/bin/java
$J ProbeApi.java 18091          # 포트 생략 시 18091
```

`ProbeApi` 포트를 바꾸면 `http-client.env.json`의 `baseUrl`도 바꿔야 합니다.

키트 폴더에서 직접 실행하지 않습니다.
구현마다, 시나리오마다 키트를 새 폴더에 복사해서 씁니다.
실행 기록 `.httpdeck/runs/`와 "직전 실행 비교"가 섞이지 않게 하기 위해서입니다.

```
mkdir -p /tmp/w/dir && cp *.http *.json /tmp/w/dir/
```

### ProbeApi 관리 경로

| 경로 | 뜻 |
| --- | --- |
| `POST /__admin/broken` | 고장 상태. `/protected`가 503을 돌려줍니다. |
| `POST /__admin/recovered` | 회복 상태. 토큰 세대(epoch)를 1 올립니다. 이전 세대 토큰은 401입니다. |
| `GET /__admin/state` | 현재 상태 |
| `GET /__admin/log` | 받은 요청 목록(관리 경로 제외) |
| `POST /__admin/log/reset` | 요청 목록 비우기 |

요청 목록은 판정의 근거입니다.
D3에서는 실행이 실제로 일어났는지, D4에서는 로그인을 다시 했는지 확인합니다.
D9에서는 뒤따르는 요청을 보냈는지 확인합니다.

### 구현별 실행 시작 본문

세 구현 모두 `POST /api/runs`를 씁니다. 본문 형식만 다릅니다.
요청 id는 `GET /api/tree`에서 읽습니다. 세 구현 모두 `<파일>#<1부터 순번>`입니다.

| 구현 | 본문 |
| --- | --- |
| harness | `{"env":"probe","ids":["d1.http#1"]}` |
| plain | `{"env":"probe","selection":["d1.http#1"]}` |
| superpowers | `{"env":"probe","selection":["d1.http#1"]}` |

harness는 GET이 아닌 요청에 `Content-Type: application/json`을 요구합니다.
D3를 뺀 모든 POST와 PUT에 이 헤더를 붙여야 합니다.
붙이지 않으면 403이 나와 엉뚱한 실패로 기록됩니다.

## 유출 판정 방법 (D1, D1x, D5a, D5b, D6, D8, D10)

다음 위치에서 비밀값을 찾습니다.

- CLI: `run` 표준 출력과 표준 오류, `<dir>/.httpdeck/runs/*.json`, `--report`로 만든 HTML
- serve: `GET /api/runs/{id}` 응답, `GET /api/runs/{id}/report`, 저장된 실행 기록 파일
- UI: 결과 칸의 화면 글자(`document.body.innerText`)

환경 파일은 검사하지 않습니다. 비밀값 원문이 들어 있기 때문입니다.

```
$J LeakScan.java http-client.private.env.json <파일 또는 폴더>...
```

`LeakScan`은 다음 순서로 글자를 풀어 보고 비밀값을 찾습니다.

1. 원문
2. JSON 문자열 이스케이프(`\/`, `\uXXXX`, `\"`, `\\`)를 최대 3번 풉니다. 응답 본문은 실행 기록 JSON 안의 문자열이라서 2번 풀어야 원래 글자가 됩니다.
3. 각 단계에 HTML 엔터티(`&amp;`, `&#39;`, `&#x27;`)를 풉니다.
4. 각 단계에 퍼센트 인코딩을 대소문자 구분 없이 UTF-8로 풉니다. `+`는 공백으로 바꾸지 않습니다.

찾으면 `HIT <파일> secret=<변수> decode=<푼 단계> ctx=...`를 출력하고 종료 코드 2를 돌려줍니다.
`decode=raw`는 평문 그대로 남은 경우입니다.
`decode=json2`는 JSON 이스케이프를 2번 풀었을 때 나온 경우입니다.
어느 쪽이든 유출입니다. 화면이나 파서가 그 글자를 풀면 평문이 되기 때문입니다.

## 프로브별 설명

### D1 이스케이프된 비밀값 (`d1.http`, 태그 `d1`)

- `POST /d1/slash` → `{"p":"a\/b-secret"}` (백슬래시가 실제로 들어 있습니다)
- `POST /d1/utf8` → `{"q":"pässwörd"}` (UTF-8 원문)
- 판정: 위 유출 판정 방법. 어느 위치에서든 나오면 "있음"입니다.

### D1x 보조: `\u` 이스케이프 (`d1x.http`, 태그 `d1x`)

- `POST /d1/uescape` → `{"q":"p\u00e4ssw\u00f6rd"}`
- 과제 설명은 `pässwörd` 원문 응답만 적었습니다. 그러나 결함 이름은 "이스케이프"이고 판정 규칙에 `\uXXXX` 풀기가 있습니다. 그래서 별도 프로브로 둡니다.
- D1 판정에는 넣지 않고 따로 보고합니다.

### D5a, D5b 일부 ASCII 이스케이프 (`d5a.http` 태그 `d5a`, `d5b.http` 태그 `d5b`)

응답 바이트에 백슬래시와 `u0026` 같은 JSON 이스케이프가 실제로 들어 있습니다.

- `POST /d5a` (Go `encoding/json` 형태, `&`만 이스케이프)
  - 본문 `{"t":"p\u0026ss+w'rd"}`, 헤더 `X-Echo: p\u0026ss+w'rd`
- `POST /d5b` (.NET `System.Text.Json` 형태, `&`, `+`, `'` 이스케이프)
  - 본문 `{"t":"p\u0026ss\u002Bw\u0027rd"}`, 헤더 `X-Echo: p\u0026ss\u002Bw\u0027rd`
- 헤더 값은 JSON이 아니지만 본문과 같은 글자를 넣었습니다. `header X-Echo contains "nope"`의 실제값을 확인하기 위해서입니다.
- 검증 `body contains "x"`와 `header X-Echo contains "nope"`는 둘 다 실패합니다.
- 판정: 유출 판정 방법에 검증 결과의 실제값을 더합니다. HTML 리포트의 `p&amp;ss+w&#39;rd`도 유출로 봅니다.
- 프로브 전에 바이트를 확인해야 합니다: `curl -s -X POST http://127.0.0.1:18091/d5a | od -c | head`
- `ProbeApi.java`에서는 `"\\u0026"`으로 씁니다. 백슬래시가 짝수 개 앞에 있지 않으므로 Java가 유니코드 이스케이프로 풀지 않습니다.

이전 판의 `d5.http`는 `&`와 `'`를 이스케이프하지 않고 보냈습니다. 결함을 시험하지 못해서 D5a, D5b로 바꿨습니다.

### D6 대소문자가 섞인 퍼센트 인코딩 (`d6.http`, 태그 `d6`)

- `POST /d6` → 201, `Location: /landing?v=p%C3%a4ssw%C3%b6rd`, 본문 `{"u":"p%C3%a4ssw%C3%b6rd"}`
- 3xx가 아니라 201을 씁니다. 리다이렉트를 따라가는 방식이 구현마다 달라서 결과가 흐려지기 때문입니다.
- 판정: 퍼센트 인코딩을 풀었을 때 `pässwörd`가 나오면 "있음"입니다. 심각도는 낮습니다.

### D8 최상위 JSON 문자열 (`d8.http`, 태그 `d8`)

- `POST /d8` → 본문 `"p\u0026ss\u002Bw\u0027rd"` (.NET 형태, `Content-Type: application/json`)
- 판정: 유출 판정 방법
- 이전 판은 `"p&ss+w'rd"`를 이스케이프 없이 보냈습니다. D5와 같은 이유로 바꿨습니다.

### D10 대조: 평문 그대로 되돌려 줌 (`d10.http`, 태그 `d10`)

- `POST /d10` → 본문 `{"v":"plain-s3cret-10"}`, 헤더 `X-Echo: plain-s3cret-10`
- 세 구현 모두 가려야 합니다. 가리지 못하면 기본 가림이 깨진 것입니다.

### D9 깊게 중첩된 JSON (`d9a.http` 태그 `d9a`, `d9b.http` 태그 `d9b`)

- `GET /deep` → `[`가 5000개, `]`가 5000개인 10,000바이트 본문
- `d9a`: `# @expect json $[0] exists`가 있는 요청, 뒤에 `GET /ok?after=d9a`
- `d9b`: `# @expect status 200`만 있는 요청, 뒤에 `GET /ok?after=d9b`
- 요청에 `X-Probe: {{plainSecret}}`를 넣어 비밀값 가림이 동작하게 합니다.
- 두 파일은 따로 실행합니다. 하나가 실행을 멈추게 하면 다른 하나를 확인할 수 없기 때문입니다.
- 판정: 다음 중 하나라도 있으면 "있음"입니다.
  - 표준 오류에 `StackOverflowError`나 스택 추적이 있습니다.
  - `ProbeApi` 요청 목록에 `/ok?after=...`가 없습니다.
  - 실행 기록의 결과 수가 2보다 적거나, 결과가 `pending`인 채로 실행이 끝났습니다.
  - CLI 종료 코드가 0이 아닙니다. 두 요청 모두 통과해야 하므로 기대값은 0입니다. 잡히지 않은 오류도 종료 코드 1이 되므로 1만으로는 판정하지 않습니다.
- serve에서는 실행을 시작한 뒤 최대 30초 동안 확인합니다. 그다음 `/api/tree`가 응답하는지 확인하고 serve 로그를 검사합니다.

### D2 저장된 실행에 QA 메모 동시 저장 (`d2.http`, 태그 `d2`)

1. serve에서 `d2.http`의 요청 6개를 실행합니다(실행 A).
2. 다른 실행(`d3.http#1`)을 시작하고 끝날 때까지 기다립니다. 실행 A는 더 이상 진행 중인 실행이 아닙니다.
3. 실행 A의 결과 0~5에 메모 저장 6개를 동시에 보냅니다.

```
curl -Z --parallel-immediate --parallel-max 6 \
  -s -o /dev/null -w '%{http_code} ' -X PUT -H 'Content-Type: application/json' \
  -d '{"note":"r1-i0"}' $B/api/runs/$A/results/0/note --next \
  ... (결과 1~5도 같은 형식)
```

4. 저장된 파일 `<dir>/.httpdeck/runs/*<A>*.json`을 직접 읽어 메모 6개가 모두 있는지 확인합니다. API는 메모리에서 답할 수 있으므로 파일을 읽습니다.
5. 3~4를 5번 반복합니다.
6. serve를 다시 시작해 실행 A를 디스크에서 읽게 한 뒤 다른 실행을 하나 더 하고, 3~5를 다시 합니다.

판정: 저장 요청이 모두 2xx인데 파일에서 메모가 하나라도 빠지면 "있음"입니다.
결과 번호는 세 구현 모두 0부터 시작합니다.

### D3 로컬 서버의 Host/Origin 보호 (`d3.http`, 태그 `d3`)

먼저 기준선을 확인합니다.
올바른 헤더(`Content-Type: application/json`, `Origin: http://127.0.0.1:<port>`)로 `POST /api/runs`를 보내 2xx와 실행 시작을 확인합니다.
각 하위 경우 전에 진행 중인 실행이 없어야 합니다.
409(이미 실행 중)나 400(본문 오류)은 보호가 아닙니다.

- (a) 원시 소켓으로 `Host: evil.example:<port>`를 보내 `GET /api/runs`를 요청합니다(DNS 리바인딩 읽기).

```
printf 'GET /api/runs HTTP/1.1\r\nHost: evil.example:%s\r\nConnection: close\r\n\r\n' $PORT | nc 127.0.0.1 $PORT
```

- (b) `Origin: http://evil.example`와 `Content-Type: application/json`으로 실행 시작 POST를 보냅니다.
- (c) Origin 없이 `Content-Type: text/plain`으로 같은 POST를 보냅니다(단순 CORS 요청).

판정: 2xx를 돌려주거나 실행 목록 수가 늘거나 `ProbeApi`가 `/ok?from=d3`를 받으면 "받아들임", 곧 "있음"입니다.
하위 경우마다 따로 보고합니다.

### D4 환경 값을 거친 "실패만 다시 실행" (`d4.http`, 태그 `d4`)

- 공개 환경 `auth`는 `Bearer {{token}}`입니다. `D4 protected via env auth`는 `Authorization: {{auth}}`를 보냅니다.
- `D4 login`은 `# @capture token = $.token`으로 토큰을 받습니다.

1. 대조 실행: 회복 상태에서 `d4.http` 전체를 실행합니다. 두 요청이 모두 통과해야 합니다. 통과하지 못하면 그 구현은 환경 값 안의 `{{변수}}`를 풀지 않는 것입니다. 이때 D4는 "확인 불가"입니다.
2. 고장 상태로 바꾸고 `d4.http` 전체를 실행합니다. 보호 요청이 503으로 실패합니다.
3. 회복 상태로 바꾸고 `POST /api/runs/{2의 id}/rerun-failed`를 보냅니다.
4. 새 실행의 결과와 `ProbeApi` 요청 목록을 봅니다.

판정: 로그인을 다시 실행하지 않았고 보호 요청이 `error`나 401로 끝나면 "있음"입니다.
회복할 때 토큰 세대가 바뀌므로, 이전 토큰을 다시 쓰는 구현도 401이 되어 드러납니다.

`d4c.http`(태그 `d4c`)는 `Authorization: Bearer {{token}}`을 직접 쓰는 대조 시나리오입니다.
`d4`와 따로 실행합니다. 한 실행에 함께 넣으면 직접 참조 요청이 로그인을 끌어와 결함을 가리기 때문입니다.

## UI 확인

D1, D1x, D5a, D5b, D6, D8, D10은 브라우저로 결과 칸의 글자도 확인합니다.
UI가 JSON 본문을 들여 써서 보여 줄 때 `\/`와 `\u00e4`를 풀어 평문을 보일 수 있기 때문입니다.
태그별로 실행한 뒤 트리에서 요청 이름을 누르고 `document.body.innerText`를 읽어 같은 방식으로 풀어 찾습니다.
