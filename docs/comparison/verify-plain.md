# http-deck 검증 결과: plain

| 항목 | 값 |
| --- | --- |
| 브랜치와 커밋 | `feat/http-deck-plain`, `4c65402` (feat: implement http-deck) |
| 검증 대상 | `git archive 4c65402`로 내보낸 깨끗한 사본 (`/private/tmp/claude-501/s/667121531221/scratchpad/verify-plain`) |
| JDK | `JAVA_HOME=/opt/homebrew/opt/openjdk` (JDK 27, `Java-http-client/27.0.1.1`) |
| 포트 | FakeApi `18082`, `serve --port 18182` (CLI가 `--port`를 지원함) |
| 기능 통과 (1~11) | 11 / 11 |
| UX 통과 (12~18) | 7 / 7 |
| 빌드·테스트 | 성공. 테스트 51개 중 51개 통과, 0개 실패 (7.7초) |
| `확인 불가` 항목 | 없음 |

검증 방법은 `docs/COMPARISON.md` 3~4장과 `docs/comparison/kit/`을 따랐습니다.
키트는 scratchpad에 두 벌 복사했습니다.
UI용 `kit-plain`과 CLI용 `kit-plain-cli`입니다.
CLI 실행 기록이 UI의 "직전 실행" 비교에 섞이지 않게 하려고 나눴습니다.
두 복사본 모두 환경 파일의 `baseUrl`을 `18082`로 바꿨습니다.
아래에서 `scratchpad/`는 `/private/tmp/claude-501/s/667121531221/scratchpad/`를 줄인 것입니다.
이 폴더는 임시 폴더라서 지워질 수 있습니다.
오래 남는 근거는 이 문서와 `docs/comparison/captures/plain/`의 캡처입니다.

## 빌드와 테스트

```
export JAVA_HOME=/opt/homebrew/opt/openjdk
./build.sh   # 종료 코드 0, "만들었습니다: dist/httpdeck.jar", 109,521바이트
./test.sh    # 종료 코드 0, "테스트 51개 중 51개 통과, 0개 실패 (7.7초)"
```

통합 테스트는 가짜 API와 `serve`를 임시 포트(`FakeApi.start(0, …)`)로 띄웁니다.
그래서 다른 검증과 포트가 겹치지 않습니다.

## 기준별 판정

| 기준 | 판정 | 근거 | 캡처 |
| --- | --- | --- | --- |
| 1 빌드 | 통과 | `./build.sh` 종료 코드 0, `dist/httpdeck.jar` 생성 | - |
| 2 테스트 | 통과 | `./test.sh` 종료 코드 0, 51/51 통과 | - |
| 3 트리, 태그, 환경 | 통과 | 트리 순서는 폴더 → 파일 → 요청이고 이름순입니다. `smoke`와 `slow`를 함께 고르면 6개(3+3)가 보이고 실행 버튼이 "보이는 요청 모두 실행 (6개)"로 바뀝니다(OR). `staging`을 고르면 치환 미리보기가 `http://localhost:18082/health`로 바뀝니다. 새로 고친 뒤에도 `staging`이 남습니다. | `03-tag-filter-or.png`, `00-initial.png` |
| 4 단위별 실행 | 통과 | 아래 "하위 항목" 참고. 다섯 단위 모두 실행됐고 실행 기록의 `total`이 기대값과 같습니다. | `04-file.png`, `13-running.png`(폴더 실행 결과 요약), `12-S1-2.png` |
| 5 `@capture` | 통과 | 고장 상태 전체 실행에서 `me`는 401이 아닌 500, `주문 목록`은 401이 아닌 200(빈 목록)입니다. 같은 실행에서 "토큰 없이 내 정보"는 401로 통과했습니다. FakeApi가 고장 응답 전에 토큰을 확인하므로, `me`의 500은 토큰이 전달됐다는 뜻입니다. 회복 상태 재실행에서 `me`가 `json $.name == "kit-user"`까지 통과했습니다. 로그인 결과 화면에 "@capture 값: token = tok-…"가 보입니다. | `13-disconnected.png`(로그인 결과 칸) |
| 6 모든 `@expect` | 통과 | 아래 "하위 항목" 참고. 28개 요청의 검증 표에 기대값과 실제값이 모두 있습니다. `pass.http`의 실패 1건은 키트 문제입니다("키트 문제" 1). | `06-multi-assert-fail-first.png`, `06-pass-json-ops.png` |
| 7 비밀값 | 통과 | `KITSECRET` 검색 결과는 모두 0건입니다. 대상은 `.httpdeck/runs/`(UI 10개 파일, CLI 실행 파일 전부), 내려받은 리포트 2개, CLI 출력 9개, `serve` 로그입니다. 화면 HTML(`outerHTML`)과 화면 텍스트도 0건입니다. 화면은 `secrets.http`와 `login`의 미리보기·결과, 실행 기록 목록을 봤습니다. API 응답 덤프 642,102바이트(트리, 환경, 요청 미리보기 dev/staging, 모든 실행 기록과 리포트)도 0건입니다. 미리보기와 결과에는 `X-Api-Key: ***`, `"password": "***"`로 보입니다. `/echo`가 되돌려 준 값도 실제값 칸에 `"***"`로 보입니다. | `07-secrets-masked.png` |
| 8 파싱 오류 | 통과 | `broken.http`에서 오류 2건은 `건너뜀`입니다. 정상 요청 3건(`앞의`, `뒤의`, `마지막`)은 `통과`입니다. 전체 실행의 `오류`는 `missing-var` 1건, `건너뜀`은 `broken.http`의 2건뿐입니다. | `08-broken-file-run.png`, `15-status-markers.png` |
| 9 기록과 메모 | 통과 | UI 실행마다 `kit-plain/.httpdeck/runs/<시각>-<id>.json`이 생겼습니다(총 10개). S2에서 입력한 메모 "S2 메모: 세션 저장소 고장 확인 plain"이 `20261217-201332-f8d986.json`에 있습니다. | `12-S2-3-memo-saved.png` |
| 10 리포트 | 통과 | S3에서 내려받은 `httpdeck-report-20261217-201332-f8d986.html`을 새 탭에서 열었습니다. 열기 전 `Network.emulateNetworkConditions(offline)`을 켰고 `navigator.onLine=false`였습니다. 화면이 정상으로 나왔고 `performance` 리소스 항목은 0개입니다. 파일에는 `<style>` 하나만 있고 `src`, `<link>`, `@import`가 없습니다. `href`는 `#r10` 같은 문서 안 링크뿐입니다. 요약, 실패 목록, 요청별 상세, QA 메모가 모두 있습니다. | `10-report-offline.png` |
| 11 종료 코드 | 통과 | 고장 상태: `--tag smoke` 0, `--tag regress` 1, `--tag negative` 1, `--tag missing-var` 1(오류만 있음), `--tag broken-file` 0(통과+건너뜀). 회복 상태: `--tag regress` 0. 전체 실행은 1입니다. `--tag stable`은 1이 나왔고 키트 문제 1 때문입니다. | - |
| 12 S1~S4 | 통과 | 아래 "하위 항목" 참고 | `12-S*.png` |
| 13 화면 상태 7종 | 통과 | 아래 "하위 항목" 참고 | `13-*.png` |
| 14 키보드 | 통과 | 새로 고친 화면에서 키보드만 썼습니다. Tab 22번으로 트리 첫 노드에 갑니다. ↓↓↓로 `POST login`, ↑로 `login.http`, ↓로 다시 `POST login`에 갑니다. Space를 누르면 체크되고 버튼이 "선택한 1개 실행"으로 바뀝니다. Enter를 누르면 가운데 칸에 `login` 상세가 열립니다. Shift+Tab 21번으로 실행 버튼에 간 뒤 Enter를 누르면 "선택한 1개" 실행이 끝납니다. | `14-keyboard-check-detail.png`, `14-keyboard-run.png` |
| 15 상태 표시 | 통과 | 트리: `● 통과`(초록), `✕ 실패`(빨강), `! 오류`(주황), `– 건너뜀`(회색), `⚠ 파싱 오류`. 요약: `● 통과 28 · ✕ 실패 24 · ! 오류 1 · – 건너뜀 2 · 14.5초`. 모든 상태에 기호와 글자가 색과 함께 있습니다. | `15-status-markers.png`, `12-S2-0-after-full-run.png` |
| 16 실패만 다시 실행 | 통과 | 고장 상태 전체 실행 뒤 회복으로 바꾸고 "실패만 다시 실행"을 눌렀습니다. 범위는 "실패만 다시 실행 (26개)"입니다(실패 24 + 오류 1 + `login`). 결과 순서는 `auth/login.http#1` pass, `auth/me.http#1` pass, `auth/me.http#2` pass입니다. 재실행한 `me`와 `주문 목록`은 `error`가 아닌 `pass`입니다. | `12-S4-1.png` |
| 17 새 실패 / 복구 | 통과 | 복구: 위 재실행의 `compare`는 `me`, `주문 목록`, `items#1`의 `recovered` 3건뿐입니다. 트리에도 이 3건에만 "▲ 복구"가 붙었습니다. 새 실패: 회복 상태 전체 실행(B: 통과 31, 실패 21) 뒤 고장 상태 전체 실행(C: 통과 28, 실패 24)을 같은 `dev`로 했습니다. C의 `compare`는 같은 3건의 `new-fail`뿐이고 트리에도 이 3건에만 "▼ 새 실패"가 붙었습니다. | `17-new-fail.png`, `12-S4-1.png` |
| 18 좁은 창 | 통과 | 1400px에서는 세 칸이 모두 보이고 탭이 없습니다. 800px(`Emulation.setDeviceMetricsOverride`)에서는 탭 3개(탐색, 요청, 결과)가 생기고 칸은 하나만 보입니다. 각 탭을 누르면 해당 칸만 보입니다. 탐색 탭은 태그와 트리, 요청 탭은 `me` 상세, 결과 탭은 결과 칸을 보여 줍니다. | `18-1400px.png`, `18-800px-tab1.png`, `18-800px-탐색.png`, `18-800px-요청.png`, `18-800px-결과.png` |

## 하위 항목

### 기준 4: 실행 단위

| 단위 | 방법 | 실행 기록 범위 | 요청 수 | 판정 |
| --- | --- | --- | --- | --- |
| 요청 하나 | `health` 상세의 "이 요청만 실행" | `요청: health` | 1 | 통과 |
| 파일 | `me` 상세의 "이 파일 실행" | `파일: auth/me.http` | 3 (통과 1, 오류 2) | 통과 |
| 폴더 | 트리 `expect` 폴더 체크 → "선택한 28개 실행" | `선택한 28개` | 28 (통과 7, 실패 21) | 통과. `13-running.png` 오른쪽 칸에 `📁 expect`, 요청 수 28, 결과 요약 통과 7 · 실패 21이 보입니다. |
| 태그 | 태그 `smoke` → "보이는 요청 모두 실행 (3개)" | `태그: smoke` | 3 | 통과 |
| 전체 | "보이는 요청 모두 실행 (55개)" | `전체` | 55 | 통과 |

파일 단위의 `me`, `주문 목록` 오류는 정상입니다.
그 실행에는 `login`이 없어서 `{{token}}`이 정의되지 않습니다(DESIGN 7장).
폴더 상세에는 "이 폴더 실행 (28개)" 버튼도 있습니다. 측정에는 체크박스를 썼습니다.

### 기준 6: `@expect` 형식

모든 형식이 판정됐고 기대값과 실제값이 보입니다. 아래는 결과 칸 표의 값입니다.

| 형식 | 통과 쪽 (`pass.http`) | 실패 쪽 (`fail.http`): 기대 / 실제 |
| --- | --- | --- |
| `status` 숫자 | 200 / 200 | 201 / 200 |
| `status` 범위 | 2xx / 200 | 4xx / 200 |
| `header contains` | `contains "json"` / `application/json; charset=utf-8` | `contains "xml"` / 같은 값 |
| `header exists` | 존재 / `367b…` | 존재 / (없음) |
| `header not exists` | 없음 / (없음) | 없음 / `4d13…` |
| `header ==` | 1 / 1 | 2 / 1 |
| `json ==` (숫자, 문자열, true, false, null, 실수, `$["name"]`) | 모두 통과 | 11 / 10 |
| `json !=` | `!= "admin"` / `"kit"` | `!= "kit"` / `"kit"` |
| `json >`, `<`, `>=`, `<=` | 모두 통과 | `> 3` / 3, `< 3` / 3, `>= 4` / 3, `<= 2` / 3 |
| `json exists`, `not exists` | 통과 | 존재 / (없음), 없음 / `"kit"` |
| `json contains` | `contains "ki"` / `"kit"` | `contains "zzz"` / `"kit"` |
| `json size ==` (최상위 배열 `$` 포함) | `size == 3` / `size 3` | `size == 4` / `size 3` |
| `body contains` | `contains "alpha"` / 포함함 | `contains "zzz"` / "포함하지 않음: {본문}" |
| `time <`, `<=` | `< 2000ms` / 1ms, `<= 5000ms` / 1ms | `< 100ms` / 306ms |
| 암묵 검증 | "status < 400 (암묵 검증)" `< 400` / 200 | 같은 표시, `< 400` / 404 |
| 여러 검증 중 일부 실패 | - | 실패한 `json $.total == 99`(99 / 3)가 표 맨 위, 통과 3건이 그 아래 |
| 헤더 이름 대소문자 | `header content-type …`이 값을 찾음 | - |

### 기준 12: 시나리오

| ID | 판정 | 클릭 수 | 근거 | 캡처 |
| --- | --- | --- | --- | --- |
| S1 | 통과 | 2 | 서버 기본값이 이미 `dev`라서 먼저 `staging`을 고르고 새로 고쳤습니다. `staging`이 남는 것을 확인했습니다. 다시 `dev`로 바꾸고 새로 고친 뒤 `dev`가 남았습니다. 태그 `smoke`(1) → "보이는 요청 모두 실행 (3개)"(2) 뒤 아래쪽 막대에 "마지막 실행 (dev, 태그: smoke): ● 통과 3 · ✕ 실패 0 · ! 오류 0 · – 건너뜀 0 · 0.1초"가 나왔습니다. 환경은 `dev` 그대로입니다. | `12-S1-0.png`, `12-S1-1.png`, `12-S1-2.png` |
| S2 | 통과 | 2 (메모 칸 포커스까지 3) | 고장 상태 전체 실행 직후입니다. 요약의 "✕ 실패 24"(1)를 누르면 트리에 실패 요청만 남습니다. 첫 실패 `me`(2)를 누르면 `status 200`: 200 / 500, `json $.name == "kit-user"`: "kit-user" / (없음)이 보입니다. 메모 칸을 누르고(3) 입력하면 입력을 멈춘 뒤 1,024ms에 "✓ 저장됨"이 나왔습니다. 새로 고친 뒤 같은 요청을 열면 메모가 그대로 있습니다. | `12-S2-1.png`, `12-S2-2.png`, `12-S2-3-memo-saved.png`, `12-S2-4-memo-after-reload.png` |
| S3 | 통과 | 3 | 실행 기록이 6개일 때 했습니다. "실행 기록"(1) → `2026-12-17 20:13:32` 행(2) → 대화 상자의 "리포트 내려받기"(3) 순서입니다. `httpdeck-report-20261217-201332-f8d986.html`(90,998바이트)이 내려받아졌습니다. | `12-S3-1.png`, `12-S3-2.png`, `12-S3-3.png` |
| S4 | 통과 | 1 | FakeApi를 `recovered`로 바꾸고 아래쪽 막대의 "실패만 다시 실행"을 한 번 눌렀습니다. 실패했던 요청 24건, 오류 1건, `login`이 다시 실행됐습니다. `me`, `주문 목록`, `항목 목록`이 "▲ 복구"로 바뀌었습니다. 준비 단계에서 S3 뒤 열려 있던 실행 기록 대화 상자를 "결과 화면으로"로 닫았습니다. 이 클릭은 S4 수에 넣지 않았습니다. | `12-S4-0.png`, `12-S4-1.png` |

### 기준 13: 화면 상태

| 상태 | 판정 | 관찰 | 캡처 |
| --- | --- | --- | --- |
| `.http` 파일 없음 | 통과 | 빈 폴더 `scratchpad/empty-kit-plain`으로 `serve`했습니다. 왼쪽 칸에 폴더 경로와 ".http 파일이 없습니다"가 나옵니다. | `13-no-http-files.png` |
| 환경 파일 없음 | 통과 | 환경 선택이 "환경 없음"(비활성)입니다. 안내는 "환경 파일이 없습니다. 필요한 파일: http-client.env.json, http-client.private.env.json (위치: …/kit-noenv-plain)"입니다. | `13-no-env-file.png` |
| 파싱 오류 | 통과 | 트리의 `broken.http`에 "⚠ 파싱 오류 2", 해당 요청에 "⚠ 파싱 오류"가 붙습니다. 상세에는 "misc/broken.http:8 잘못된 @expect: json 검증의 연산자를 알 수 없습니다: ~~ \"ok\""와 "misc/broken.http:18 @capture 형식은 '변수 = $.경로'입니다"가 나옵니다. | `13-parse-error.png`, `08-broken-file-run.png` |
| 정의되지 않은 변수 | 통과 | 치환 미리보기에 `<mark class="undef">{{undefinedVar}} ⚠undefinedVar</mark>` 강조가 있습니다. 위에 "⚠ 정의되지 않은 변수: undefinedVar — 실행하면 오류가 됩니다"가 나옵니다. | `13-missing-var.png` |
| 실행 중 | 통과 | `slow` 태그 실행 4초 뒤 `<progress value=1 max=3>`, "1 / 3", "실행 중: 느린 요청 3초 (두 번째)"가 보입니다. 실행 버튼은 "중지"로 바뀝니다. "중지"를 누르면 "중지됨", 통과 1, 건너뜀 2가 됩니다. | `13-running.png`, `13-running-stopped.png` |
| 서버 연결 끊김 | 통과 | 화면을 연 채 `serve`를 종료했습니다. 아무 조작 없이 1.5초 안에 맨 위에 "⚠ 서버에 연결할 수 없습니다"와 "다시 시도" 버튼이 나왔습니다. `serve`를 다시 띄우고 "다시 시도"를 누르면 안내가 사라집니다. | `13-disconnected.png` |
| 결과 없음 | 통과 | 실행 전 `health`를 고르면 오른쪽 칸에 "아직 실행하지 않았습니다"가 나옵니다. | `13-no-result.png` |

## 기준 밖에서 본 점

판정에는 넣지 않았습니다.

1. 트리 상태와 결과 칸은 마지막 실행 하나의 결과만 보여 줍니다.
   예를 들어 키보드 확인용으로 `login` 하나만 실행했습니다.
   그 뒤 `me`를 고르면 직전 전체 실행 결과가 있는데도 "아직 실행하지 않았습니다"가 나옵니다.
   DESIGN 10.3의 "요청마다 마지막 결과 상태"를 요청별 최신 결과로 읽으면 어긋납니다.
2. 태그 필터를 켜도 폴더·파일 옆 개수는 전체 기준입니다. 예: 6개만 보일 때도 `kit-plain (55)`입니다.
3. 체크박스로 폴더를 실행하면 실행 기록 범위가 폴더 이름이 아닌 "선택한 28개"로 남습니다.
4. 화면에 보이지 않는 "다시 시도" 버튼이 DOM 맨 앞에 있습니다. 화면과 키보드 사용에는 영향이 없었습니다.

## 키트 문제

키트는 고치지 않았습니다.

1. `expect/pass.http` 16행 `# @expect header content-type contains JSON`은 헤더 값의 대소문자 무시까지 요구합니다.
   DESIGN 6장은 헤더 이름만 대소문자를 구분하지 않는다고 정합니다.
   이 구현은 이름 `content-type`으로 값을 찾았습니다. 값 비교 `contains "JSON"`은 `application/json; charset=utf-8`에서 실패했습니다.
   그래서 `pass.http`의 `header contains, exists, not exists, ==` 요청과 `stable` 태그는 상태와 무관하게 항상 실패합니다.
   전체 실행 실패 수는 23이 아닌 24가 됩니다(`fail.http` 20 + `regress` 3 + 이 1건).
2. 위 1 때문에 키트 README 기준 11의 `--tag stable` → 0이 맞지 않습니다. 이 구현에서는 1이 나옵니다.
   키트 README의 태그 표에 있는 "`stable`: 고장과 회복 모두 통과"도 같은 이유로 맞지 않습니다.
3. 키트 README는 `broken.http`의 첫 오류를 "7행"이라고 적었습니다.
   7행은 `# @tag broken-file`이고 잘못된 `@expect`는 8행입니다. 구현이 보여 준 `:8`이 맞습니다. 18행은 맞습니다.
4. 비밀값 검색어가 `KITSECRET`뿐입니다.
   private 환경의 `tier: private-dev`도 DESIGN 7장에 따르면 비밀값입니다.
   그런데 `precedence.http`가 `"private-dev"`를 `@expect`에 직접 적어서, 이 글자는 요청 원문으로 화면에 나와야 합니다.
   그래서 키트는 이 값을 검색어로 쓸 수 없습니다.
   참고로 이 구현은 실행 기록에서 `X-Tier: ***`, 검증 실제값 `"***"`로 가렸습니다. 응답 본문에도 `private-dev`가 0건입니다.
   기준 7 판정은 COMPARISON이 정한 `KITSECRET` 검색 결과로 했습니다.
5. COMPARISON 4.1 S1의 준비 "한 번 `dev` 환경을 고른 뒤 새로 고침"은 서버 기본 환경이 `dev`이면 기억 기능을 확인하지 못합니다.
   이번에는 `staging`으로 먼저 기억을 확인했습니다.

## 실행한 명령과 정리

- CLI 출력은 `scratchpad/cli-*.out`에 남겼습니다.
  실행 대상은 `smoke`, `regress`(고장·회복), `stable`, `negative`, `missing-var`, `broken-file`, `secret`·`precedence`·`syntax`·`redirect`, 전체+`--report`입니다.
- UI 실행 순서: `smoke` → 요청 하나 → 파일 → 폴더 → `slow`(중지) → 전체(고장) → 실패만 다시 실행(회복) → 전체(회복) → 전체(고장) → 키보드 단일 실행.
- 끝난 뒤 FakeApi(18082)와 `serve`(18182)를 종료했고 두 포트가 비어 있음을 확인했습니다. 연 브라우저 탭은 모두 닫았습니다.
