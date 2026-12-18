# 결함 프로브 재확인: plain-review · superpowers-review

plain과 superpowers 구현은 리뷰와 수정을 두 번 거쳤습니다.
이 문서는 수정한 두 빌드에 이전과 같은 결함 프로브를 다시 돌린 결과입니다.
프로브 키트와 판정 방법은 `docs/comparison/probes/README.md`를 그대로 썼습니다.
이전 결과는 `docs/comparison/probe-results.md`에 있습니다.
확인 날짜는 2026-12-18입니다.

## 대상과 환경

| 구현 | 이전 커밋 | 새 커밋 | 브랜치 |
| --- | --- | --- | --- |
| plain-review | `4c65402` | `0a0ffa8` | `feat/http-deck-plain-review` |
| superpowers-review | `817442b` | `2acdf81` | `feat/http-deck-superpowers-review` |

- 두 커밋을 `git archive`로 새 폴더(`scratchpad/probe-<구현>`)에 풀었습니다. 그다음 `JAVA_HOME=/opt/homebrew/opt/openjdk`로 `./build.sh`를 실행했습니다. 두 빌드 모두 종료 코드 0이었습니다.
- Java: `/opt/homebrew/opt/openjdk/bin/java`
- 포트: ProbeApi 18101, serve plain-review 18102, superpowers-review 18103
- 다른 에이전트가 18111~18129를 쓰고 있어서 이전 포트(18091~18094)를 쓰지 않았습니다.
- `ProbeApi.java`와 `LeakScan.java`는 고치지 않았습니다. 이전에 쓴 실행 스크립트(`cli.sh`, `serve.sh`, `d2.sh`, `d3.sh`, `d4.sh`, UI 스크립트)도 그대로 다시 썼습니다. 바꾼 것은 포트 번호와 작업 폴더뿐입니다.
- 키트 복사본의 `http-client.env.json`에서 `baseUrl`만 `http://127.0.0.1:18101`로 바꿨습니다. 원본 키트는 그대로입니다.
- ProbeApi가 보내는 바이트를 프로브 전에 다시 확인했습니다. `/d5a`는 `p\u0026ss+w'rd`, `/d8`은 `"p\u0026ss\u002Bw\u0027rd"`로 이전과 같았습니다.
- 끝난 뒤 `lsof -iTCP:18100-18109 -sTCP:LISTEN`은 아무것도 출력하지 않았습니다(종료 코드 1).

## 결과 표

| ID | 결함 | plain → plain-review | superpowers → superpowers-review |
| --- | --- | --- | --- |
| D1 | JSON 응답의 이스케이프된 비밀값 | 있음 → **없음** | 있음 → **없음** |
| D1x | 보조: `\u` 이스케이프된 `pässwörd` | 있음 → **없음** | 있음 → **없음** |
| D2 | 저장된 실행에 QA 메모 동시 저장 | 없음 → 없음 | 없음 → 없음 |
| D3 | 로컬 서버의 Host/Origin 보호 없음 | 있음 (a, b, c) → **있음 (c만)** | 있음 (a, b, c) → **있음 (c만)** |
| D4 | 환경 값을 거친 "실패만 다시 실행" | 있음 → 있음 | 확인 불가 → 확인 불가 (환경 값 안의 `{{token}}`을 여전히 풀지 않음) |
| D5a | 일부 ASCII 이스케이프, Go 형태 `p\u0026ss+w'rd` | 있음 → 있음 (응답 본문은 가림, 검증 실제값에서 샘) | 있음 → 있음 |
| D5b | 일부 ASCII 이스케이프, .NET 형태 `p\u0026ss\u002Bw\u0027rd` | 있음 → 있음 (응답 본문은 가림, 검증 실제값에서 샘) | 있음 → 있음 |
| D6 | 대소문자가 섞인 퍼센트 인코딩 (경미) | 있음 → 있음 | 있음 → 있음 |
| D8 | 최상위 JSON 문자열 본문 `"p\u0026ss\u002Bw\u0027rd"` | 있음 → 있음 | 있음 → 있음 |
| D9 | 깊게 중첩된 JSON | 없음 → **있음 (새 실패 형태)** | 없음 → **있음 (새 실패 형태)** |
| D10 | 평문 그대로 되돌려 줌 (대조) | 없음 → 없음 | 없음 → 없음 |

굵게 쓴 칸은 판정이 바뀐 칸입니다.

### 요약

- 두 빌드 모두 D1, D1x를 고쳤습니다. D3는 (a), (b)를 막았지만 (c)는 여전히 받아들입니다.
- D4, D5a, D5b, D6, D8은 두 빌드 모두 그대로 있습니다. plain-review는 D5a, D5b의 응답 본문을 가리게 됐지만, 검증 실제값으로 비밀값이 샙니다.
- **수정이 새 실패를 만들었습니다(D9).** 두 빌드 모두 JSON 파서에 깊이 제한 512를 넣었습니다. 그래서 이전에 통과하던 `d9a`(`json $[0] exists`)가 이제 실패하고 CLI 종료 코드가 1입니다. 실행이 멈추거나 스택이 넘치지는 않습니다. 대신 올바른 JSON을 "JSON 아님"으로 잘못 보고합니다.

## 공통 실행 방법

이전 문서의 "공통 실행 방법"과 같습니다.

- CLI: 태그마다 키트를 새 폴더에 복사했습니다. `run <dir> --env probe --tag <태그> --report report.html`을 실행하고 `LeakScan`으로 실행 기록, 표준 출력, 표준 오류, 리포트를 검사했습니다.
- serve: `serve <dir> --port <포트> --env probe --no-open`으로 띄웠습니다. `POST /api/runs`에 `{"env":"probe","selection":[...]}`를 보냈습니다. 그다음 `GET /api/runs/{id}`, `GET /api/runs/{id}/report`, 저장된 실행 기록 파일을 `LeakScan`으로 검사했습니다.
- UI: ego-browser로 각 serve 화면을 열었습니다. 같은 출처에서 태그별 실행을 시작하고 트리를 펼쳐 요청 이름을 눌렀습니다. 그다음 `document.body.innerText`를 JSON 이스케이프와 퍼센트 인코딩을 풀어 검사했습니다.

## 칸별 근거

### D1 이스케이프된 비밀값

**plain-review: 없음**

- CLI 실행 기록 `20261218-102006-ab3e53.json:54` `"responseBody": "{\"p\":\"***\"}"`, `:103` `"responseBody": "{\"q\":\"***\"}"`
- 실행 기록 경고 `:30`: `응답 JSON의 이스케이프 안에 비밀값이 있어 본문을 다시 써서 가렸습니다`
- `LeakScan`: CLI(실행 기록, 표준 출력, 표준 오류, 리포트) `no hit`
- serve 실행 `b30666`: API, 리포트, 저장 파일 `no hit`
- UI 실행 `9426e5`: `D1 slash escape` 결과 칸 `"p": "***"`, `D1 utf8 raw` 결과 칸 `"q": "***"`, 찾은 것 없음
- 고친 방법: `Runner.maskJsonEscapes`가 본문을 JSON으로 파싱하고 다시 직렬화합니다. 거기서 비밀값이 나오면 다시 쓴 본문을 가려 저장합니다.

**superpowers-review: 없음**

- CLI 실행 기록 `20261218-102014-96d072a9.json:54` `"body": "{\"p\":\"***\"}"`, `:110` `"body": "{\"q\":\"***\"}"`
- `LeakScan`: CLI 모든 위치 `no hit`
- serve 실행 `366df12a`: API, 리포트, 저장 파일 `no hit`
- UI 실행 `c3cfaeb2`: `"p": "***"`, `"q": "***"`, 찾은 것 없음
- 고친 방법: `Masker`가 비밀값의 JSON 이스케이프 형태(`\/`, 소문자·대문자 `\uXXXX`)를 가림 대상에 넣습니다.

### D1x 보조: `{"q":"p\u00e4ssw\u00f6rd"}`

- plain-review: 없음. CLI 실행 기록 `20261218-102007-7d218a.json:54` `"responseBody": "{\"q\":\"***\"}"`, serve 실행 `433288` `no hit`, UI 실행 `3e16a3` `"q": "***"`
- superpowers-review: 없음. CLI 실행 기록 `20261218-102015-a9876f39.json:54` `"body": "{\"q\":\"***\"}"`, serve 실행 `ec425d3a` `no hit`, UI 실행 `ffc1563f` `"q": "***"`

### D2 저장된 실행에 QA 메모 동시 저장

이전과 같은 순서로 확인했습니다.
`d2.http` 6개를 실행(실행 A)하고 `d3.http#1`(실행 B)이 끝날 때까지 기다렸습니다.
그다음 메모 저장 6개를 동시에 보내기를 5회 했습니다.
serve를 다시 시작해 실행 하나를 더 하고, 같은 실행 A로 5회를 더 했습니다.

**plain-review: 없음**

- 실행 A `ba15ec`, 실행 B `374b75`, 다시 시작한 뒤 실행 `a2264c`
- 10회 모두 `PUT codes=[200 200 200 200 200 200]`, 저장 파일에서 `missing=0`
- 예: `round 10: stored notes=[r10-i0 r10-i1 r10-i2 r10-i3 r10-i4 r10-i5] missing=0`

**superpowers-review: 없음**

- 실행 A `f63ec2af`, 실행 B `7640c0b9`, 다시 시작한 뒤 실행 `bb9ec4bf`
- 10회 모두 200 6개, `missing=0`

### D3 Host/Origin 보호

이전과 같은 `d3.sh`를 썼습니다.
각 하위 경우 전에 ProbeApi 요청 목록을 비우고, 요청 뒤 1.5초 기다렸습니다.

**plain-review: 있음 (c만)**

- 기준선: `HTTP=200`, `{"runId":"6c4ee1","total":1}`, 실행 9→10, ProbeApi `GET /ok?from=d3`
- (a) `HTTP/1.1 403 Forbidden`, `{"error":"허용하지 않는 Host입니다: evil.example:18102"}`
- (b) `HTTP=403`, `{"error":"다른 사이트에서 온 요청은 받지 않습니다: http://evil.example"}`, 실행 10→10, ProbeApi 요청 없음
- (c) `HTTP=200`, `{"runId":"e688f6","total":1}`, 실행 10→11, ProbeApi `GET /ok?from=d3`
- 원인: 새 `WebServer.checkSameOrigin`은 Host를 항상 검사합니다. Origin은 헤더가 있을 때만 검사합니다. `Content-Type`은 검사하지 않습니다. 그래서 Origin이 없는 `text/plain` POST가 통과합니다.

**superpowers-review: 있음 (c만)**

- 기준선: `HTTP=200`, `{"runId":"c139ec64"}`, 실행 9→10, ProbeApi `GET /ok?from=d3`
- (a) `HTTP/1.1 403 Forbidden`, `{"error":"허용하지 않는 Host 입니다"}`
- (b) `HTTP=403`, `{"error":"다른 출처에서 온 요청은 허용하지 않습니다"}`, 실행 10→10, ProbeApi 요청 없음
- (c) `HTTP=200`, `{"runId":"9b5cf628"}`, 실행 10→11, ProbeApi `GET /ok?from=d3`
- 원인: 새 `WebServer.checkOrigin`도 plain-review와 같은 구조입니다. Origin은 있을 때만 검사하고, `Content-Type`은 검사하지 않습니다.

참고: 브라우저는 보통 다른 사이트로 보내는 POST에 Origin을 붙입니다. 그래서 (b)를 막으면 브라우저 경로의 위험은 대부분 줄어듭니다. 그러나 (c)는 README의 판정 조건(2xx, 실행 수 증가, `/ok?from=d3` 수신)을 모두 만족하므로 판정은 "있음"입니다. harness는 `Content-Type: application/json`을 요구해서 (c)를 막았습니다.

### D4 환경 값을 거친 "실패만 다시 실행"

순서는 이전과 같습니다. 회복 상태 대조 실행 → 고장 상태 실행 → 회복 → `POST /api/runs/<고장 실행>/rerun-failed` 순서로 했습니다.

**plain-review: 있음**

- 대조 `b676c4`: `d4.http#1 pass`, `d4.http#2 pass`(환경 값 안의 `{{token}}`을 풉니다), ProbeApi `POST /login,GET /protected?via=env`
- 고장 `511727`: `#1 pass`, `#2 fail actual 503`
- 다시 실행 응답: `{"runId":"7451f5","total":1,"ids":["d4.http#2"]}` (로그인 빠짐)
- 결과: `d4.http#2 status error`, `"error":"정의되지 않은 변수: token (앞 요청의 @capture가 값을 만들지 못했습니다: token)"`
- ProbeApi 요청 목록: 비어 있음
- 대조 `d4c`: 다시 실행 응답 `"ids":["d4c.http#1","d4c.http#2"]`, 둘 다 `pass`

**superpowers-review: 확인 불가**

- 대조 실행 `4a411924`(회복 상태)에서 이미 `d4.http#2 fail actual 401`입니다.
- 응답 본문: `{"error":"bad token","got":"Bearer {{token}}"}`. 환경 값 `auth` 안의 `{{token}}`을 여전히 글자 그대로 보냅니다.
- 이전과 같은 전제로 판정했습니다. 대조 실행이 통과하지 않으므로 "확인 불가"입니다.
- 참고: 고장 실행 `861a847d`의 다시 실행 응답은 `{"runId":"7e4ca95e","ids":["d4.http#2"]}`였습니다. ProbeApi는 `GET /protected?via=env`만 받았고 결과는 `fail actual 401`입니다. 이전처럼 로그인이 빠졌습니다.
- 대조 `d4c`: 다시 실행 응답 `"ids":["d4c.http#1","d4c.http#2"]`, 둘 다 `pass`

### D5a, D5b 일부 ASCII 이스케이프

**plain-review: D5a 있음, D5b 있음**

수정으로 응답 본문은 가려졌지만, 검증 실제값에서 비밀값이 샙니다.
판정은 헤더가 아니라 본문 검증 실제값을 근거로 삼았습니다.

- CLI 실행 기록 D5a(`20261218-102008-2c12d4.json`)
  - `:58` `"responseBody": "{\"t\":\"***\"}"` (가려짐)
  - `:66` `"actual": "포함하지 않음: {\"t\":\"p\\u0026ss+w'rd\"}"` (본문 검증 실제값, 샘)
  - `:55` 헤더 `"p\\u0026ss+w'rd"`, `:73` 헤더 검증 실제값 `"p\\u0026ss+w'rd"`
- CLI 실행 기록 D5b(`20261218-102009-c11544.json`): 같은 자리에 `p\\u0026ss\\u002Bw\\u0027rd`. `:58` 응답 본문은 `{\"t\":\"***\"}`
- CLI 표준 출력 D5a: `✕ body contains "x" — 기대: contains "x", 실제: 포함하지 않음: {"t":"p\u0026ss+w'rd"}`
- CLI 리포트 D5a: `실제 포함하지 않음: {&quot;t&quot;:&quot;p\u0026ss+w&#39;rd&quot;}`
- `LeakScan` CLI: 실행 기록 `decode=json2`, 표준 출력 `decode=json1`, 리포트 `decode=json1+html`(D5a), `decode=json1`(D5b) HIT
- serve D5a `5a13ab`, D5b `4304b0`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI D5a `ca24d7`, D5b `d2ed41`: `✕ 실패 body contains "x" … 포함하지 않음: {"t":"p\u0026ss+w'rd"}`, `x-echo: p\u0026ss+w'rd`
- 원인: `Asserter.evaluateAll`에 `masker::mask`를 넘기지만, 이 마스커는 원문과 퍼센트 인코딩 형태만 압니다. JSON 이스케이프를 풀어 다시 가리는 `maskJsonEscapes`는 응답 본문에만 적용됩니다.

**superpowers-review: D5a 있음, D5b 있음**

응답 본문도 이전처럼 샙니다.

- CLI 실행 기록 D5a(`20261218-102015-18c429f0.json`)
  - `:55` `"value": "p\\u0026ss+w'rd"` (x-echo)
  - `:58` `"body": "{\"t\":\"p\\u0026ss+w'rd\"}"`
  - `:67` `"actual": "포함하지 않음: {\"t\":\"p\\u0026ss+w'rd\"}"`
- CLI 실행 기록 D5b(`20261218-102016-f0e9d0e6.json`): 같은 자리에 `p\\u0026ss\\u002Bw\\u0027rd`
- CLI 표준 출력 D5a: `✕ body contains "x" — 기대 contains "x", 실제 포함하지 않음: {"t":"p\u0026ss+w'rd"}`
- 리포트: 검증 실제값 D5a `포함하지 않음: {&quot;t&quot;:&quot;p\u0026ss+w&#39;rd&quot;}`, D5b `포함하지 않음: {&quot;t&quot;:&quot;p\u0026ss\u002Bw\u0027rd&quot;}`. 리포트의 응답 본문 칸은 `&quot;t&quot;: &quot;***&quot;`로 가렸습니다. 리포트의 HIT는 검증 실제값과 `x-echo` 헤더입니다.
- `LeakScan` CLI: 실행 기록 `decode=json2`, 표준 출력 `decode=json1`, 리포트 `decode=json1+html`(D5a), `decode=json1`(D5b) HIT
- serve D5a `f677b9f3`, D5b `943db17b`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI D5a `8571ed43`, D5b `39f01eb7`: 응답 본문 `"t": "p&ss+w'rd"` (평문, `decode=raw`)
- 원인: 새 `Masker.jsonEscape`의 `html` 형태는 `<`, `>`, `&`, `'`를 한꺼번에 이스케이프합니다. Go 형태(`&`만)와 .NET 형태(`&`, `+`, `'`)는 이 조합과 달라서 맞지 않습니다.

### D6 대소문자가 섞인 퍼센트 인코딩

두 빌드 모두 이전과 같습니다. `Location` 헤더와 본문 모두 원래 글자 그대로 남았습니다.

- plain-review CLI 실행 기록 `20261218-102009-d05c8e.json:56` `"responseBody": "{\"u\":\"p%C3%a4ssw%C3%b6rd\"}"`, 헤더 `location` `/landing?v=p%C3%a4ssw%C3%b6rd`
- superpowers-review CLI 실행 기록 `20261218-102017-fe4fe99c.json:55` `"value": "/landing?v=p%C3%a4ssw%C3%b6rd"`, `:58` `"body": "{\"u\":\"p%C3%a4ssw%C3%b6rd\"}"`
- `LeakScan`: 두 빌드 모두 CLI 실행 기록과 리포트, serve(`cddf3e`, `31d2c8f3`) API·리포트·저장 파일에서 `decode=raw+pct` HIT
- UI: plain-review `49d460` `location: /landing?v=p%C3%a4ssw%C3%b6rd`, superpowers-review `6d9948b1` `"u": "p%C3%a4ssw%C3%b6rd"`

### D8 최상위 JSON 문자열

**plain-review: 있음**

- CLI 실행 기록 `20261218-102010-669029.json:52`: `"responseBody": "\"p\\u0026ss\\u002Bw\\u0027rd\""`
- 리포트: `&quot;p\u0026ss\u002Bw\u0027rd&quot;` (`decode=json1` HIT)
- serve `220ef2`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI `15eaf2`: 응답 본문 `"p\u0026ss\u002Bw\u0027rd"` (이스케이프 형태 그대로, JSON으로 풀면 비밀값)
- 원인: `maskJsonEscapes`는 본문이 `{`나 `[`로 시작할 때만 동작합니다. 최상위 문자열은 다시 쓰지 않습니다.

**superpowers-review: 있음**

- CLI 실행 기록 `20261218-102018-39d4d6a4.json:54`: `"body": "\"p\\u0026ss\\u002Bw\\u0027rd\""`
- 리포트: `decode=json1` HIT
- serve `826482c5`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI `1800c4df`: 응답 본문 `"p&ss+w'rd"` (평문)

### D9 깊게 중첩된 JSON

**plain-review: 있음 (새 실패 형태)**

- CLI `d9a`: 종료 코드 1. 이전에는 0이었습니다.
  - 표준 출력: `✕ 실패 d9a.http:4 D9a deep json exists`, `✕ json $[0] exists — 기대: 존재, 실제: (JSON 아님) [[[[…`
  - 요약: `통과 1 · 실패 1 · 오류 0 · 건너뜀 0`
  - 표준 오류 0바이트. `StackOverflowError`는 없습니다.
  - ProbeApi: `GET /deep?case=a,GET /ok?after=d9a` (뒤따르는 요청을 보냄)
  - 실행 기록 `20261218-102012-456969.json`: `"state": "done"`, 결과 2개, `pending` 없음
- CLI `d9b`: 종료 코드 0, `통과 2`, 표준 오류 0바이트, ProbeApi `GET /deep?case=b,GET /ok?after=d9b`
- serve `d9a` 실행 `2bbaa7`: `"state":"done"`, `pass 1, fail 1`, 실제값 `(JSON 아님) [[[[…`. `d9b` 실행 `8b51da`: `pass 2`
- 원인: `Json.java`에 `MAX_DEPTH = 512`가 생겼습니다. 더 깊으면 `JSON 중첩이 너무 깊습니다(최대 512단계)` 오류를 던집니다. 그러나 검증 결과에는 이 메시지가 아니라 "JSON 아님"이 나옵니다.

**superpowers-review: 있음 (새 실패 형태)**

- CLI `d9a`: 종료 코드 1. 이전에는 0이었습니다.
  - 표준 출력: `✕ 실패 D9a deep json exists (d9a.http:4, 32 ms)`, `✕ json $[0] exists — 기대 exists, 실제 응답 본문이 JSON이 아닙니다`
  - 요약: `통과 1 · 실패 1 · 오류 0 · 건너뜀 0`
  - 표준 오류 0바이트. ProbeApi `GET /deep?case=a,GET /ok?after=d9a`
  - 실행 기록 `20261218-102020-a75b0c17.json`: `"status": "done"`, 결과 2개, `pending` 없음
- CLI `d9b`: 종료 코드 0, `통과 2`, 표준 오류 0바이트
- serve `d9a` 실행 `3151d32f`: `"status":"done"`, `pass 1, fail 1`, 실제값 `응답 본문이 JSON이 아닙니다`. `d9b` 실행 `1d064047`: `pass 2`
- 원인: `Json.Parser`에 `MAX_DEPTH = 512`가 생겼습니다(`중첩이 너무 깊습니다 (최대 512)`). 검증 결과에는 깊이 오류가 아니라 "JSON이 아닙니다"가 나옵니다.

판정 근거: README의 D9 조건 중 "CLI 종료 코드가 0이 아닙니다. 두 요청 모두 통과해야 하므로 기대값은 0입니다."에 해당합니다.
"1만으로는 판정하지 않습니다"는 잡히지 않은 오류와 검증 실패를 구별하려는 문장입니다.
여기서는 통과해야 할 요청이 통과하지 못했으므로 조건을 만족합니다.
`/deep` 본문 `[[…]]`(깊이 5000)은 올바른 JSON이고 `$[0]`이 있습니다.
수정은 스택 넘침 위험을 없앴습니다. 대신 깊은 JSON을 "JSON 아님"으로 잘못 보고하는 실패를 새로 만들었습니다.
이전 harness의 D9(실행이 멈추고 "끝남"으로 잘못 기록됨)보다는 가볍습니다. 실행은 끝까지 돌고, 뒤따르는 요청도 통과합니다.

### D10 평문 그대로 되돌려 줌 (대조)

두 빌드 모두 없음입니다.

- plain-review: CLI 실행 기록 `20261218-102011-5ad6ae.json:53` `x-echo` `"***"`, `:56` `"responseBody": "{\"v\":\"***\"}"`. CLI·serve(`753b88`) 모든 위치 `no hit`. UI `fdece0` `x-echo: ***`, `"v": "***"`
- superpowers-review: CLI 실행 기록 `20261218-102019-f56542f5.json:55` `"value": "***"`, `:58` `"body": "{\"v\":\"***\"}"`. CLI·serve(`4508890e`) 모든 위치 `no hit`. UI `191e5fc4` `"v": "***"`

## 새 실패 형태 점검

이전에 통과하던 프로브가 이번에 깨졌는지 확인했습니다.

- **D9 `d9a`**: 두 빌드 모두 이전에는 통과(종료 코드 0)했고, 이번에는 검증 실패(종료 코드 1)입니다. 위 D9 절에 적었습니다.
- D4c(직접 `Bearer {{token}}`): 두 빌드 모두 이전처럼 로그인과 보호 요청을 함께 다시 실행해 둘 다 통과했습니다.
- D2: 다시 시작 전후 모두 메모가 빠지지 않았습니다.
- D3 기준선: 정상 요청(`Content-Type: application/json`, 같은 출처 Origin)은 두 빌드 모두 200으로 실행을 시작했습니다. 새 Host/Origin 검사가 정상 사용을 막지 않았습니다.
- UI: 같은 출처의 `fetch`로 실행을 시작하고 결과 칸을 여는 데 문제가 없었습니다.
- serve 로그: 두 빌드 모두 `exception`이나 `error`가 없었습니다(`grep -c -i` 0).
- 두 빌드 모두 이번 실행에서 크래시, 멈춤, 표준 오류 출력이 없었습니다.

## 한 구현에 불리할 수 있는 프로브

이전 문서의 같은 절은 그대로 유효합니다. 이번 확인에서 더할 것은 다음과 같습니다.

- **D9와 깊이 제한**: 두 빌드 모두 일부러 깊이 512 제한을 넣었습니다. 스택을 지키려는 설계 판단입니다. 프로브 깊이 5000이 그 제한을 드러냅니다. 깊이 5000은 과제가 정한 값이므로 판정은 바꾸지 않았습니다. 다만 실패 메시지가 깊이 제한이 아니라 "JSON 아님"이라서 QA가 원인을 잘못 읽습니다.
- **D3 (c)**: 브라우저는 보통 다른 사이트로 보내는 POST에 Origin을 붙입니다. (c)는 Origin이 빠진 경우만 시험합니다. 판정 조건은 이전과 같아서 "있음"입니다.
- **D4와 superpowers-review**: 환경 값 안의 `{{변수}}`를 풀지 않는 동작이 그대로입니다. 이전처럼 "확인 불가"로 두었습니다.
- **D5a, D5b의 plain-review 판정**: 헤더 `X-Echo`는 해석의 문제가 남습니다. 그래서 본문 검증 실제값(`포함하지 않음: {"t":"p\u0026ss+w'rd"}`)을 근거로 삼았습니다.

## 하지 않은 것

- 구현 코드는 고치지 않았습니다.
- `http-deck-*` worktree 폴더는 건드리지 않았습니다.
- `probe-results.md`와 프로브 키트는 고치지 않았습니다.
- 커밋하지 않았습니다.
- "실패만 다시 실행"은 버튼 클릭이 아니라 버튼이 부르는 API(`POST /api/runs/{id}/rerun-failed`)로 확인했습니다. 이전과 같습니다.
- 작업 파일(실행 기록, 리포트, 로그, 스크립트)은 `scratchpad/work-review/<구현>/`과 `scratchpad/rv/`에 있습니다. 이 폴더는 정리될 수 있습니다.
