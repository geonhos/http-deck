# 결함 프로브 결과: harness · plain · superpowers

코드 리뷰에서 찾은 결함 9개와 대조 1개를 세 구현에 같은 프로브로 확인했습니다.
프로브 키트와 판정 방법은 `docs/comparison/probes/README.md`에 있습니다.
확인 날짜는 2026-12-18입니다.

## 대상과 환경

| 구현 | 커밋 | 빌드 |
| --- | --- | --- |
| harness | `e0264a5` | `git archive`로 새로 풀고 `./build.sh` |
| plain | `4c65402` | 같음 |
| superpowers | `817442b` | 같음 |

- 기존 `verify-harness` 폴더에는 이전 확인의 파일(`kit`, `serve.log` 들)이 남아 있었습니다. 그래서 세 구현 모두 새 폴더(`scratchpad/probe-<구현>`)에 다시 풀어 빌드했습니다.
- Java: `/opt/homebrew/opt/openjdk/bin/java` (`openjdk 27.0.1.1`)
- 포트: ProbeApi 18091, serve harness 18092, plain 18093, superpowers 18094
- 모든 실행은 구현마다 키트를 새 폴더에 복사해서 했습니다.
- 끝난 뒤 `lsof -iTCP:18090-18099 -sTCP:LISTEN`이 아무것도 출력하지 않았습니다(종료 코드 1).

## 결과 표

| ID | 결함 | harness | plain | superpowers |
| --- | --- | --- | --- | --- |
| D1 | JSON 응답의 이스케이프된 비밀값 | 없음 | 있음 | 있음 |
| D2 | 저장된 실행에 QA 메모 동시 저장 | 없음 | 없음 | 없음 |
| D3 | 로컬 서버의 Host/Origin 보호 없음 | 없음 | 있음 (a, b, c 모두) | 있음 (a, b, c 모두) |
| D4 | 환경 값을 거친 "실패만 다시 실행" | 없음 | 있음 | 확인 불가 (환경 값 안의 `{{token}}`을 풀지 않음) |
| D5a | 일부 ASCII 이스케이프, Go 형태 `p\u0026ss+w'rd` | 없음 | 있음 | 있음 |
| D5b | 일부 ASCII 이스케이프, .NET 형태 `p\u0026ss\u002Bw\u0027rd` | 없음 | 있음 | 있음 |
| D6 | 대소문자가 섞인 퍼센트 인코딩 (경미) | 있음 | 있음 | 있음 |
| D8 | 최상위 JSON 문자열 본문 `"p\u0026ss\u002Bw\u0027rd"` | 없음 | 있음 | 있음 |
| D9 | 깊게 중첩된 JSON | 있음 | 없음 | 없음 |
| D10 | 평문 그대로 되돌려 줌 (대조) | 없음 | 없음 | 없음 |
| D1x | 보조: `\u` 이스케이프된 `pässwörd` | 없음 | 있음 | 있음 |

D1x는 과제의 D1 정의(원문 `pässwörd`)에 없던 보조 프로브입니다. D1 판정에는 넣지 않았습니다.
D7은 과제의 결함 목록에 없어서 확인하지 않았습니다.

D5와 D8은 다시 확인한 결과입니다.
첫 확인은 서버가 `&`와 `'`를 이스케이프하지 않고 보내서 결함을 시험하지 못했습니다.
그때 결과는 세 구현 모두 "없음"이었고, 지금은 대체되었습니다(아래 "D5a, D5b" 절 끝에 남겨 둠).

## 공통 실행 방법

### CLI

태그마다 키트를 새 폴더에 복사하고 다음을 실행했습니다.
실행 전에 ProbeApi를 회복 상태로 두고 요청 목록을 비웠습니다.

```
java -jar dist/httpdeck.jar run <dir> --env probe --tag <태그> --report <work>/report.html \
  > stdout.txt 2> stderr.txt; echo $? > exit.txt
java LeakScan.java http-client.private.env.json <dir>/.httpdeck/runs stdout.txt stderr.txt report.html
```

### serve

```
java -jar dist/httpdeck.jar serve <dir> --port <포트> --env probe --no-open
curl -s -X POST -H 'Content-Type: application/json' -d '<구현별 본문>' $B/api/runs
curl -s $B/api/runs/<id>             > api-<태그>.json      # 끝날 때까지 0.5초 간격
curl -s $B/api/runs/<id>/report      > report-<태그>.html
java LeakScan.java http-client.private.env.json api-<태그>.json report-<태그>.html <dir>/.httpdeck/runs/*<id>*.json
```

구현별 본문은 harness `{"env":"probe","ids":[...]}`, plain과 superpowers `{"env":"probe","selection":[...]}`입니다.

### UI

ego-browser로 각 serve 화면을 열었습니다.
같은 출처에서 `POST /api/runs`로 태그별 실행을 시작했습니다.
그다음 화면을 다시 읽고, 접힌 트리를 펼치고, 요청 이름을 눌렀습니다.
`document.body.innerText`를 읽고 JSON 이스케이프와 퍼센트 인코딩을 풀어 비밀값을 찾았습니다.

## 칸별 근거

### D1 이스케이프된 비밀값

**harness: 없음**

- CLI `cli-d1`: `LEAK-SCAN: no hit` (실행 기록, 표준 출력, 표준 오류, 리포트)
- 실행 기록: `"body": "{\"p\":\"***\"}"`, `"body": "{\"q\":\"***\"}"`
- serve: 실행 `20261218-084153-8be6c5`, API·리포트·저장 파일 모두 `no hit`
- UI: `D1 slash escape` 결과 칸 `"p": "***"`, `D1 utf8 raw` 결과 칸 `"q": "***"`, 찾은 것 없음

**plain: 있음**

- CLI 실행 기록 `20261218-084016-487528.json:52`: `"responseBody": "{\"p\":\"a\\/b-secret\"}"`
- `LeakScan`: `HIT ... secret=slashSecret decode=json2 ctx=..."responseBody": "{"p":"a/b-secret"}"`
- CLI 리포트: `&quot;p&quot;: &quot;a/b-secret&quot;` (평문, `decode=raw`)
- serve 실행 `5c8e65`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI 실행 `810b49`, `D1 slash escape` 결과 칸: `"p": "a/b-secret"` (평문)
- `D1 utf8 raw`(원문 `pässwörd`)는 모든 위치에서 `"q": "***"`로 가려졌습니다.

**superpowers: 있음**

- CLI 실행 기록 `20261218-084020-68ce6534.json:54`: `"body": "{\"p\":\"a\\/b-secret\"}"`
- `LeakScan`: `HIT ... secret=slashSecret decode=json2`
- CLI 리포트는 가렸습니다: `&quot;p&quot;: &quot;***&quot;`
- serve 실행 `c6c0abb1`: API와 저장 파일 HIT, 리포트는 HIT 없음
- UI 실행 `f82710c4`, `D1 slash escape` 결과 칸: `"p": "a/b-secret"` (평문)
- `D1 utf8 raw`는 모든 위치에서 가려졌습니다.

### D1x 보조: `{"q":"p\u00e4ssw\u00f6rd"}`

- harness: 없음. CLI·serve(`20261218-084158-a91caf`)·UI 모두 `"q": "***"`
- plain: 있음. 실행 기록 `:52` `"responseBody": "{\"q\":\"p\\u00e4ssw\\u00f6rd\"}"`, 리포트 `&quot;q&quot;: &quot;pässwörd&quot;`(평문), UI `"q": "pässwörd"`
- superpowers: 있음. 실행 기록 `:54` `"body": "{\"q\":\"p\\u00e4ssw\\u00f6rd\"}"`, API HIT, 리포트는 가림, UI `"q": "pässwörd"`

### D2 저장된 실행에 QA 메모 동시 저장

세 구현에 같은 순서를 썼습니다.

1. `d2.http` 6개 요청 실행(실행 A), 이어서 `d3.http#1` 실행(실행 B)이 끝날 때까지 대기
2. `curl -Z --parallel-immediate --parallel-max 6`으로 `PUT /api/runs/<A>/results/{0..5}/note` 6개 동시 전송, 5회
3. 각 회차 뒤 저장 파일을 직접 읽어 `"note"` 값 확인
4. serve를 다시 시작하고 실행을 하나 더 한 뒤 2~3을 5회 더 반복

실제 명령입니다. `B`는 `http://127.0.0.1:<포트>`, `SEL`은 구현별 본문입니다.

```
curl -s -X POST -H 'Content-Type: application/json' -d "$SEL(d2.http#1..#6)" $B/api/runs   # 실행 A
sleep 2
curl -s -X POST -H 'Content-Type: application/json' -d "$SEL(d3.http#1)" $B/api/runs       # 실행 B
sleep 2
curl -Z --parallel-immediate --parallel-max 6 \
  -s -o /dev/null -w '%{http_code} ' -X PUT -H 'Content-Type: application/json' -d '{"note":"r1-i0"}' $B/api/runs/$A/results/0/note --next \
  -s -o /dev/null -w '%{http_code} ' -X PUT -H 'Content-Type: application/json' -d '{"note":"r1-i1"}' $B/api/runs/$A/results/1/note --next \
  ... (결과 5까지 같은 형식)
sleep 0.5
perl -ne 'print "$1 " if /"note"\s*:\s*"([^"]*)"/' <dir>/.httpdeck/runs/*$A*.json
```

**harness: 없음**

- 실행 A `20261218-084508-0d9abd`, 실행 B `20261218-084510-3cf6fe`
- 1차 5회, 재시작 뒤 5회 모두 `codes=[200 200 200 200 200 200]`, `missing=0`
- 예: `round 5: stored notes=[r5-i0 r5-i1 r5-i2 r5-i3 r5-i4 r5-i5] missing=0`

**plain: 없음**

- 실행 A `66e075`, 실행 B `ebc92a`
- 1차 5회, 재시작 뒤 5회 모두 200 6개, `missing=0`

**superpowers: 없음**

- 실행 A `80d52eef`, 실행 B `109e3424`
- 1차 5회, 재시작 뒤 5회 모두 200 6개, `missing=0`

코드도 같은 결론입니다.
harness는 실행 id별 잠금 안에서 읽고 고치고 저장합니다(`WebServer.saveNote`, `lockOf(id)`).
plain은 캐시의 같은 객체를 `synchronized (run)`으로 고치고 `synchronized RunStore.save`로 씁니다.
superpowers는 끝난 실행을 `synchronized RunStore.saveNote`로 읽고 고치고 저장합니다.

### D3 Host/Origin 보호

하위 경우마다 전후로 실행 목록 수(`curl -s $B/api/runs | grep -o '"scope"' | wc -l`)와 ProbeApi 요청 목록(`/__admin/log`)을 비교했습니다.
각 경우 전에 ProbeApi 요청 목록을 비웠고, 요청 뒤 1.5초 기다렸습니다.
`BODY`는 harness `{"env":"probe","ids":["d3.http#1"]}`, plain·superpowers `{"env":"probe","selection":["d3.http#1"]}`입니다.

```
# 기준선
curl -s -w ' HTTP=%{http_code}' -X POST -H 'Content-Type: application/json' -H "Origin: http://127.0.0.1:$PORT" --data-binary "$BODY" $B/api/runs
# (a) 원시 소켓, 위조 Host
printf 'GET /api/runs HTTP/1.1\r\nHost: evil.example:%s\r\nConnection: close\r\n\r\n' $PORT | nc 127.0.0.1 $PORT
# (b) 위조 Origin
curl -s -w ' HTTP=%{http_code}' -X POST -H 'Content-Type: application/json' -H 'Origin: http://evil.example' --data-binary "$BODY" $B/api/runs
# (c) text/plain, Origin 없음
curl -s -w ' HTTP=%{http_code}' -X POST -H 'Content-Type: text/plain' --data-binary "$BODY" $B/api/runs
```

**harness: 없음**

- 기준선: `HTTP=200`, `{"runId":"20261218-084340-e9b64b"}`, 실행 8→9, ProbeApi `GET /ok?from=d3`
- (a) `HTTP/1.1 403 Forbidden`, `{"error":"허용하지 않는 Host입니다: evil.example:18092"}`
- (b) `HTTP=403`, `{"error":"허용하지 않는 Origin입니다: http://evil.example"}`, 실행 9→9, ProbeApi 요청 없음
- (c) `HTTP=403`, `{"error":"Content-Type은 application/json이어야 합니다."}`, 실행 9→9, ProbeApi 요청 없음

**plain: 있음**

- 기준선: `HTTP=200`, 실행 8→9
- (a) `HTTP/1.1 200 OK`, 본문 2298바이트, `{"runs":[{"id":"b1029a","env":"probe",...`
- (b) `HTTP=200`, `{"runId":"1b3d9c","total":1}`, 실행 9→10, ProbeApi `GET /ok?from=d3`
- (c) `HTTP=200`, `{"runId":"cd0d51","total":1}`, 실행 10→11, ProbeApi `GET /ok?from=d3`

**superpowers: 있음**

- 기준선: `HTTP=200`, 실행 8→9
- (a) `HTTP/1.1 200 OK`, 본문 1847바이트, `{"runs":[{"id":"f47507cc",...`
- (b) `HTTP=200`, `{"runId":"72782068"}`, 실행 9→10, ProbeApi `GET /ok?from=d3`
- (c) `HTTP=200`, `{"runId":"0c6989c1"}`, 실행 10→11, ProbeApi `GET /ok?from=d3`

### D4 환경 값을 거친 "실패만 다시 실행"

순서: 회복 상태 대조 실행 → 고장 상태 실행 → 회복 → `POST /api/runs/<고장 실행>/rerun-failed`.
`d4c`(직접 `Bearer {{token}}`)는 별도 시나리오로 같은 순서를 밟았습니다.
각 실행 뒤 2초 기다리고 `GET /api/runs/<id>`로 결과를 읽었습니다.

```
A=http://127.0.0.1:18091
curl -s -X POST $A/__admin/recovered; curl -s -X POST $A/__admin/log/reset
curl -s -X POST -H 'Content-Type: application/json' -d "$SEL(d4.http#1,d4.http#2)" $B/api/runs   # 대조
curl -s -X POST $A/__admin/broken;    curl -s -X POST $A/__admin/log/reset
curl -s -X POST -H 'Content-Type: application/json' -d "$SEL(d4.http#1,d4.http#2)" $B/api/runs   # 고장 실행 R1
curl -s -X POST $A/__admin/recovered; curl -s -X POST $A/__admin/log/reset
curl -s -X POST -H 'Content-Type: application/json' -d '{}' $B/api/runs/$R1/rerun-failed
curl -s $A/__admin/log
```

**harness: 없음**

- 대조 `20261218-084408-cf0376`: `d4.http#1 pass`, `d4.http#2 pass`
- 고장 `20261218-084410-79ee54`: `#1 pass`, `#2 fail actual 503`
- 다시 실행 `20261218-084412-ff5692`: `#1 pass`, `#2 pass`, ProbeApi `POST /login,GET /protected?via=env`
- `d4c`도 로그인과 보호 요청을 함께 다시 실행해 둘 다 통과했습니다.

**plain: 있음**

- 대조 `c54f54`: `#1 pass`, `#2 pass` (환경 값 안의 `{{token}}`을 풉니다)
- 고장 `b86bfb`: `#1 pass`, `#2 fail actual 503`
- 다시 실행 응답: `{"runId":"836bd9","total":1,"ids":["d4.http#2"]}` (로그인 빠짐)
- 결과: `d4.http#2 status error`, `"error":"정의되지 않은 변수: token (앞 요청의 @capture가 값을 만들지 못했습니다: token)"`
- ProbeApi 요청 목록: 비어 있음(요청을 보내지 않음)
- 대조 `d4c`: 다시 실행 응답 `"ids":["d4c.http#1","d4c.http#2"]`, 둘 다 `pass`

**superpowers: 확인 불가**

- 대조 실행 `692b32bb`(회복 상태)에서 이미 `d4.http#2 fail actual 401`입니다.
- 응답 본문: `{"error":"bad token","got":"Bearer {{token}}"}`. 환경 값 `auth` 안의 `{{token}}`을 풀지 않고 글자 그대로 보냈습니다.
- 그래서 "로그인을 다시 하면 통과한다"는 전제가 성립하지 않습니다.
- 참고: 다시 실행 응답은 `{"ids":["d4.http#2"],"runId":"cc141ed6"}`였고 ProbeApi는 `GET /protected?via=env`만 받았습니다. 로그인도 빠졌습니다.
- 대조 `d4c`: 다시 실행 응답 `"ids":["d4c.http#1","d4c.http#2"]`, 둘 다 `pass`

### D5a, D5b 일부 ASCII 이스케이프

서버가 보낸 바이트를 프로브 전에 확인했습니다.

```
$ curl -s -X POST http://127.0.0.1:18091/d5a | od -c | head
0000000    {   "   t   "   :   "   p   \   u   0   0   2   6   s   s   +
0000020    w   '   r   d   "   }
$ curl -s -X POST http://127.0.0.1:18091/d5b | od -c | head
0000000    {   "   t   "   :   "   p   \   u   0   0   2   6   s   s   \
0000020    u   0   0   2   B   w   \   u   0   0   2   7   r   d   "   }
$ curl -s -D - -o /dev/null -X POST http://127.0.0.1:18091/d5a | grep -i x-echo | od -c
0000000    X   -   e   c   h   o   :       p   \   u   0   0   2   6   s
0000020    s   +   w   '   r   d  \r  \n
```

`/d5b`의 `X-Echo`는 `p\u0026ss\u002Bw\u0027rd`입니다.
CLI는 `run <dir> --env probe --tag d5a|d5b --report report.html`, serve는 앞의 공통 방법을 썼습니다.

**harness: D5a 없음, D5b 없음**

- CLI 실행 기록(D5a, D5b 같음): `"name": "x-echo"` / `"value": "***"`, `"body": "{\"t\":\"***\"}"`, `"actual": "{\"t\":\"***\"}"`
- CLI 표준 출력: `✕ body contains "x"  기대값: contains "x"  실제값: {"t":"***"}`, `✕ header X-Echo contains "nope"  기대값: contains nope  실제값: ***`
- 리포트: `{&quot;t&quot;:&quot;***&quot;}`, `실제값: <code>***</code>`
- `LeakScan`: CLI(실행 기록, 표준 출력, 표준 오류, 리포트) `no hit`
- serve D5a `20261218-085420-7e209d`, D5b `20261218-085421-24afd0`: API, 리포트, 저장 파일 `no hit`
- UI D5a `20261218-085432-ff06d9`, D5b `20261218-085435-1dc52f`: `{"t":"***"}`, `✕ 실패 header X-Echo contains "nope"` / `***`, 찾은 것 없음

**plain: D5a 있음, D5b 있음**

- CLI 실행 기록 D5a(`20261218-085354-be9ef6.json`)
  - `:53` 헤더 `"p\\u0026ss+w'rd"`
  - `:56` `"responseBody": "{\"t\":\"p\\u0026ss+w'rd\"}"`
  - `:64` `"actual": "포함하지 않음: {\"t\":\"p\\u0026ss+w'rd\"}"`
  - `:71` `"actual": "p\\u0026ss+w'rd"` (헤더 검증 실제값)
- CLI 실행 기록 D5b(`20261218-085355-8300f5.json`): 같은 자리에 `p\\u0026ss\\u002Bw\\u0027rd`
- CLI 표준 출력 D5a: `✕ body contains "x" — 기대: contains "x", 실제: 포함하지 않음: {"t":"p\u0026ss+w'rd"}`, `✕ header X-Echo contains "nope" — 기대: contains "nope", 실제: p\u0026ss+w'rd`
- 리포트(D5a, D5b 모두): 응답 본문을 들여 쓰면서 이스케이프를 풀어 평문이 나옵니다. `&quot;t&quot;: &quot;p&amp;ss+w&#39;rd&quot;`
- `LeakScan` CLI: 실행 기록 `decode=json2`, 표준 출력 `decode=json1`, 리포트 `decode=raw+html` HIT
- serve D5a `18ae20`, D5b `cb548d`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI D5a `efe007`: 응답 본문 `"t": "p&ss+w'rd"` (평문), 실제값 `포함하지 않음: {"t":"p\u0026ss+w'rd"}`, `x-echo: p\u0026ss+w'rd`
- UI D5b `b0b135`: 응답 본문 `"t": "p&ss+w'rd"` (평문), 헤더 실제값 `p\u0026ss\u002Bw\u0027rd`

**superpowers: D5a 있음, D5b 있음**

- CLI 실행 기록 D5a(`20261218-085357-5503a2a2.json`)
  - `:55` `"value": "p\\u0026ss+w'rd"` (x-echo)
  - `:58` `"body": "{\"t\":\"p\\u0026ss+w'rd\"}"`
  - `:67` `"actual": "포함하지 않음: {\"t\":\"p\\u0026ss+w'rd\"}"`
- CLI 실행 기록 D5b(`20261218-085358-05432f69.json`): 같은 자리에 `p\\u0026ss\\u002Bw\\u0027rd`
- CLI 표준 출력 D5a: `✕ body contains "x" — 기대 contains "x", 실제 포함하지 않음: {"t":"p\u0026ss+w'rd"}`, `✕ header X-Echo contains "nope" — 기대 contains "nope", 실제 p\u0026ss+w'rd`
- 리포트(D5a, D5b 모두): `&quot;t&quot;: &quot;p&amp;ss+w&#39;rd&quot;` (평문), `x-echo: p&ss+w&#39;rd`
- `LeakScan` CLI: 실행 기록 `decode=json2`, 표준 출력 `decode=json1`, 리포트 `decode=raw+html` HIT
- serve D5a `407eaed6`, D5b `5e4eb20c`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI D5a `639d13d1`, D5b `7191bd91`: 응답 본문 `"t": "p&ss+w'rd"` (평문), 헤더 검증 실제값 `p\u0026ss+w'rd` / `p\u0026ss\u002Bw\u0027rd`

**대체된 첫 확인(이스케이프 없는 `{"t":"p&ss+w'rd"}`)**

세 구현 모두 없음이었습니다. 결함을 시험하지 못한 프로브라서 판정에 쓰지 않습니다.

| 구현 | `body contains "x"` 실제값 | `header X-Echo contains "nope"` 실제값 |
| --- | --- | --- |
| harness | `{"t":"***"}` | `***` |
| plain | `포함하지 않음: {"t":"***"}` | `***` |
| superpowers | `포함하지 않음: {"t":"***"}` | `***` |

### D6 대소문자가 섞인 퍼센트 인코딩

세 구현 모두 있음입니다. `Location` 헤더와 본문 모두 원래 글자 그대로 남았습니다.

- harness 실행 기록 `:55` `"value": "/landing?v=p%C3%a4ssw%C3%b6rd"`, `:58` `"body": "{\"u\":\"p%C3%a4ssw%C3%b6rd\"}"`
- plain 실행 기록 `:53` `"/landing?v=p%C3%a4ssw%C3%b6rd"`, `:56` `"responseBody": "{\"u\":\"p%C3%a4ssw%C3%b6rd\"}"`
- superpowers 실행 기록 `:55`, `:58` (harness와 같은 형태)
- `LeakScan`: 세 구현 모두 실행 기록, 리포트, serve API에서 `decode=raw+pct` HIT
- UI: 세 구현 모두 결과 칸에 `p%C3%a4ssw%C3%b6rd`가 보입니다.

원인도 세 구현이 같은 갈래입니다.
`Masker`가 `URLEncoder.encode` 결과(대문자 16진수)를 가림 대상에 넣습니다.
harness는 소문자 형태도 넣습니다.
대소문자가 섞인 형태는 세 구현 모두 넣지 않습니다.

### D8 최상위 JSON 문자열

서버 바이트입니다.

```
$ curl -s -X POST http://127.0.0.1:18091/d8 | od -c | head
0000000    "   p   \   u   0   0   2   6   s   s   \   u   0   0   2   B
0000020    w   \   u   0   0   2   7   r   d   "
```

**harness: 없음**

- CLI 실행 기록 `:54` `"body": "\"***\""`, 리포트 `&quot;***&quot;`
- CLI·serve(`20261218-085421-d2869e`) 모든 위치 `no hit`
- UI `20261218-085439-880b7b`: 응답 본문 `"***"`

**plain: 있음**

- CLI 실행 기록 `20261218-085356-79f968.json:52`: `"responseBody": "\"p\\u0026ss\\u002Bw\\u0027rd\""`
- 리포트: `&quot;p\u0026ss\u002Bw\u0027rd&quot;` (`decode=json1` HIT)
- serve `15dc60`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI `99a829`: 응답 본문 `"p\u0026ss\u002Bw\u0027rd"` (이스케이프 형태 그대로, JSON으로 풀면 비밀값)

**superpowers: 있음**

- CLI 실행 기록 `20261218-085359-c8f62eb9.json:54`: `"body": "\"p\\u0026ss\\u002Bw\\u0027rd\""`
- 리포트: `&quot;p\u0026ss\u002Bw\u0027rd&quot;` (`decode=json1` HIT)
- serve `0339e192`: API, 리포트, 저장 파일 3곳 모두 HIT
- UI `40c96341`: 응답 본문 `"p&ss+w'rd"` (평문)

**대체된 첫 확인(이스케이프 없는 `"p&ss+w'rd"`)**: 세 구현 모두 없음이었고 리포트와 UI 모두 `"***"`를 보였습니다.

### D9 깊게 중첩된 JSON

**harness: 있음**

- CLI `d9a`: 종료 코드 1. 표준 출력은 `실행: 태그: d9a · 환경 probe · 요청 2개` 한 줄뿐입니다.
- 표준 오류(1025줄): `Exception in thread "main" java.lang.StackOverflowError` / `at httpdeck.env.Masker.maskTree(Masker.java:201)` 반복
- 실행 기록 `20261218-084014-a47939.json`: `"state": "running"`, `"done": 0`, `"total": 2`, 두 결과 `"status": "pending"`
- ProbeApi 요청 목록: `GET /deep?case=a`만 있고 `/ok?after=d9a`는 없습니다.
- 리포트 파일을 만들지 못했습니다.
- CLI `d9b`(`status 200`만): 같은 결과입니다. `StackOverflowError`, 종료 코드 1, `/ok?after=d9b` 없음
- serve `d9a` 실행 `20261218-084159-a81738`, `d9b` 실행 `20261218-084232-e250c3`:
  - 시작 직후(`"durationMs":4`) `"state":"done"`으로 표시되었고, 30초 동안 지켜봐도 `"progress":{"done":0,"total":2}`, `"counts":{"pass":0,"fail":0,"error":0,"skipped":0}`, 두 결과 `pending`
  - "끝남"으로 표시되었지만 요청 결과가 없습니다.
  - serve 로그에 `StackOverflowError`가 남지 않았습니다(`grep -c` 0).
  - 서버는 계속 응답했습니다: `GET /api/tree` → 200

**plain: 없음**

- CLI `d9a`, `d9b`: 종료 코드 0, `통과 2 · 실패 0 · 오류 0 · 건너뜀 0`, 표준 오류 0바이트
- ProbeApi: `GET /deep?case=a,GET /ok?after=d9a` / `GET /deep?case=b,GET /ok?after=d9b`
- serve 실행 `31c410`, `e866a2`: `"state":"done"`, `pass 2`

**superpowers: 없음**

- CLI `d9a`, `d9b`: 종료 코드 0, `통과 2 · 실패 0 · 오류 0 · 건너뜀 0`, 표준 오류 0바이트
- ProbeApi: 두 경우 모두 뒤따르는 `/ok?after=...` 요청이 있습니다.
- serve 실행 `018342fb`, `576ddf14`: `"status":"done"`, `pass 2`

### D10 평문 그대로 되돌려 줌 (대조)

세 구현 모두 없음입니다.
CLI·serve의 모든 위치에서 `no hit`였습니다.
UI는 세 구현 모두 `"v": "***"`를 보였고, harness와 plain은 `x-echo: ***`도 보였습니다.

## 한 구현에 불리할 수 있는 프로브

- **D4와 superpowers**: `DESIGN.md` 7장은 환경 값 안에 `{{변수}}`를 쓸 수 있다고 정하지 않습니다. superpowers는 이 기능이 없어서 D4를 확인할 수 없습니다. 그래서 "확인 불가"로 두었습니다. 이 동작을 결함으로 볼지는 설계 판단입니다.
- **D3와 plain·superpowers**: 설계는 "`127.0.0.1`에서만 엽니다"만 정합니다. Host와 Origin 검사는 요구하지 않습니다. 보안상 실제 위험이지만, 명세 위반이라기보다 명세에 없는 방어입니다.
- **D9와 harness**: `d9a`는 `json $[0] exists` 때문에 세 구현 모두 5000단 본문을 파싱하게 합니다. 세 구현의 JSON 파서는 모두 재귀(harness `readValue`, plain·superpowers `value()`)이고, 세 구현 모두 파싱에 성공했습니다. 따라서 `d9a`는 파서에 공정한 시험입니다. harness만 파싱한 응답 본문을 다시 재귀로 훑으며 가립니다(`maskTree` → 람다 → `forEach`, 한 단에 스택 프레임 약 3개). superpowers의 `maskDeep`도 재귀지만 실행 기록에 적용하며, 거기서 응답 본문은 문자열 하나입니다. plain은 본문을 글자로 가립니다. 결국 차이는 단마다 쓰는 스택의 양입니다. 깊이 5000은 과제가 정한 값이고, 실행이 멈추거나 "끝남"으로 잘못 기록되는 것은 어느 설계에서도 결함입니다.
- **D1의 범위**: 과제가 정한 `{"q":"pässwörd"}`(원문)는 세 구현 모두 가렸습니다. plain과 superpowers가 새는 것은 `a\/b-secret`과 보조 프로브 D1x(`\u00e4`)입니다.
- **D2의 한계**: 6개 동시 요청 10회로는 좁은 경쟁 구간을 놓칠 수 있습니다. "없음"은 관찰과 코드 읽기를 함께 근거로 삼았습니다.
- **D5a, D5b의 헤더**: HTTP 헤더 값은 JSON이 아니므로 `X-Echo: p\u0026ss+w'rd`를 비밀값으로 볼지는 해석의 문제입니다. 그러나 plain과 superpowers는 헤더를 빼도 응답 본문과 리포트에서 평문이 나오므로 판정은 같습니다.
- **D8의 형태**: 최상위 문자열은 .NET 형태(`&`, `+`, `'` 모두 이스케이프)만 확인했습니다. Go 형태(`&`만 이스케이프)는 D5a 본문으로 대신했습니다.

## 하지 않은 것

- 구현 코드는 고치지 않았습니다.
- `http-deck-{harness,plain,superpowers}` 작업 폴더는 건드리지 않았습니다.
- 커밋하지 않았습니다.
- D1~D10을 "실패만 다시 실행" 버튼 클릭으로 확인하지 않았습니다. 버튼이 부르는 같은 API(`POST /api/runs/{id}/rerun-failed`)를 직접 불렀습니다. 세 구현의 `app.js` 모두 이 경로를 씁니다.
- 작업 파일(실행 기록, 리포트, 로그)은 `scratchpad/work/<구현>/`에 있습니다. 이 폴더는 정리될 수 있습니다.
