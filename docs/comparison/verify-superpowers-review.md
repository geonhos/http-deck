# superpowers-review 구현 검증 결과

| 항목 | 값 |
| --- | --- |
| 브랜치와 커밋 | `feat/http-deck-superpowers-review`, `2acdf81` |
| 검증 위치 | `git archive 2acdf81`로 푼 깨끗한 복사본 (`/private/tmp/claude-501/s/667121531221/scratchpad/verify-superpowers-review`) |
| JDK | `JAVA_HOME=/opt/homebrew/opt/openjdk` (JDK 27) |
| 가짜 API | 키트 `FakeApi.java`, 포트 18121 |
| `serve` 포트 | 18122 (`--port 18122 --no-open`) |
| 키트 | 키트 복사본의 `http-client.env.json`에서 `dev`, `staging`의 포트를 18121로 바꿈. 그 밖의 파일은 바꾸지 않음 |
| 기능 통과 (1~11) | 11 / 11 |
| UX 통과 (12~18) | 7 / 7 |
| 빌드·테스트 | 성공, 테스트 58개 (`58 passed, 0 failed`) |
| `확인 불가` 항목 | 없음 |

캡처는 모두 `docs/comparison/captures/superpowers-review/`에 있습니다. 아래 표에서는 파일 이름만 적습니다.

## 빌드와 테스트

- `./build.sh`: 종료 코드 0, `빌드 완료: dist/httpdeck.jar`. `dist/httpdeck.jar`는 96,303바이트입니다.
- `./test.sh`: 종료 코드 0, 마지막 줄 `58 passed, 0 failed`. `PASS` 줄도 58개입니다.
- 새로 보이는 테스트 예: `WebServerTest.localHostCheck`, `rejectsForeignHostAndCrossOriginWrites`, `concurrentLaunchesStartOnlyOneRun`, `treeRerenderKeepsKeyboardFocus`.

## 기준별 판정

| 기준 | 판정 | 근거 | 캡처 |
| --- | --- | --- | --- |
| 1 빌드 | 통과 | `./build.sh` 종료 코드 0, `dist/httpdeck.jar` 생성 | - |
| 2 테스트 | 통과 | `./test.sh` 종료 코드 0, 테스트 58개 모두 통과 | - |
| 3 트리, 태그, 환경 | 통과 | 트리는 폴더 → 파일 → 요청 순서이고 이름순입니다(auth, expect, items, misc, smoke.http). 태그 `regress`와 `negative`를 함께 고르면 실행 버튼이 "보이는 요청 모두 실행 (24개)"입니다(4+20, OR). 검색 `orders`는 1개로 거릅니다. 환경을 `staging`으로 바꾸면 치환 미리보기가 `GET http://localhost:18121/health`로 바뀌고, 그 상태로 실행하면 요약이 "마지막 실행 (staging)"입니다. | `00-initial.png`, `03-tag-filter.png`, `03-search.png`, `03-env-staging-localhost.png` |
| 4 실행 단위 | 통과 | 하위 항목 5개 모두 통과. 아래 "하위 항목" 참고 | `04-single.png`, `04-file.png`, `04-folder.png`, `12-S1-smoke-summary.png`, `12-S2-0-full-run-broken.png` |
| 5 `@capture` | 통과 | 회복 상태 CLI `--tag regress`는 종료 코드 0입니다. UI "실패만 다시 실행" 기록(`f9fbb9e4`)에서 `login`이 `captured: ["token"]`이고, 이어서 `me`, `orders`가 `pass`입니다. 회복 상태 전체 실행에서도 `me`가 `status 200`, `$.name == "kit-user"`를 통과했습니다. | `12-S4-rerun-failed.png`, `17-recovered-mark-fullrun.png` |
| 6 모든 `@expect` | 통과 | 형식 6종과 암묵 검증, 다중 검증 일부 실패를 모두 판정하고 기대값과 실제값을 보여 줍니다. 아래 "하위 항목" 참고 | `06-*.png`, `12-S2-2-expected-actual.png` |
| 7 비밀값 | 통과 | `KITSECRET` 검색 결과 모두 0건입니다. 대상: UI 쪽 `.httpdeck/runs/` 12개 파일, CLI 쪽 `.httpdeck/runs/` 6개 파일, UI에서 내려받은 리포트, CLI `--report` 리포트, 모든 실행의 `/api/runs/{id}`와 `/api/runs/{id}/report`, `/api/requests/...`(`secrets`, `login`, `precedence`를 `dev`, `staging`으로), CLI 출력 6개, `serve` 로그 8개, 가짜 API 로그. 이전 검증처럼 조각 `7f3a9c`, `b41e2d`로도 파일들을 검색했고 0건입니다. 화면은 요청 55개의 상세를 하나씩 열고 `<details>`를 모두 펼친 뒤 `outerHTML`을 검색했습니다(0건). 실행 기록 창도 0건입니다. 화면에는 `X-Api-Key: ***`, `"password": "***"`, 검증 실제값 `"***"`가 보입니다. | `07-secret-masked.png` |
| 8 파싱 오류 | 통과 | CLI와 UI 전체 실행 모두 `broken.http`의 정상 요청 3개는 `통과`, 오류 요청 2개는 `건너뜀`입니다. 전체 결과: `통과 28 · 실패 24 · 오류 1 · 건너뜀 2`. 오류 위치는 `misc/broken.http:8`, `misc/broken.http:18`입니다. | `13-parse-error.png`, `12-S2-0-full-run-broken.png` |
| 9 기록과 메모 | 통과 | 실행마다 `.httpdeck/runs/<시작시각>-<id>.json`이 생깁니다. 예: `20261218-102148-331a899c.json`. 메모 `QA메모-S2 세션 저장소 500 확인`을 입력하자 이 파일에 저장되었습니다(`grep -l`로 확인). | `12-S2-3-memo-saved.png`, `12-S2-4-memo-after-reload.png` |
| 10 리포트 오프라인 | 통과 | 내려받은 `httpdeck-report-331a899c.html`(74,968바이트)을 새 탭에서 열었습니다. 탭에는 `Network.emulateNetworkConditions offline:true`를 걸었고, 같은 탭에서 `https://example.com/`이 `ERR_INTERNET_DISCONNECTED`로 막히는 것을 먼저 확인했습니다. 리포트는 정상으로 열렸습니다(`navigator.onLine=false`, 스타일시트 1개는 내장). 파일 안에 `<script>`, `<link>`, 외부 `src`/`href`가 없습니다. 요약, 실패 목록, 요청별 상세, QA 메모가 들어 있습니다. | `10-report-offline.png` |
| 11 종료 코드 | 통과 | `--tag smoke` 0. 고장 상태 `--tag regress` 1. 회복 상태 `--tag regress` 0. `--tag negative` 1. 전체(고장) 1. `--tag stable`은 1이며 키트 문제 때문입니다(아래 "키트 문제"). | - |
| 12 S1~S4 | 통과 | 하위 항목 4개 모두 통과. 아래 "하위 항목" 참고 | `12-S1-*.png`, `12-S2-*.png`, `12-S3-*.png`, `12-S4-*.png` |
| 13 화면 상태 7종 | 통과 | 7종 모두 통과. 아래 "하위 항목" 참고 | `13-*.png` |
| 14 키보드 | 통과 | 새로 고친 뒤 Tab 22번으로 트리 첫 노드(`auth`)에 갑니다. 경로: 환경 → 실행 → 다시 읽기 → 실행 기록 → 검색 → 태그 16개 → 트리. ↓로 이동하고, ←는 부모로, →는 다시 자식으로 갑니다. Space로 `login`과 `로그인 실패`를 체크하자 버튼이 "▶ 선택한 2개 실행"으로 바뀌었습니다. Enter로 가운데 칸에 상세가 열렸습니다. 이어서 Tab만 12번 눌러(결과 칸 → 아래쪽 막대 → 위쪽 막대 순서로 돎) "선택한 2개 실행"에 가서 Enter를 누르자 실행되었습니다(`통과 2`). | `14-keyboard-check-detail.png`, `14-keyboard-run.png` |
| 15 상태 표시 | 통과 | 트리에 `● 통과` 28, `✕ 실패` 24, `⚠ 오류` 1, `– 건너뜀` 2(`⚠ 파싱 오류` 4곳과 함께)가 색과 함께 보입니다. 아래쪽 요약도 `● 통과 28 · ✕ 실패 24 · ⚠ 오류 1 · – 건너뜀 2`입니다. | `15-status-tree.png`, `12-S2-0-full-run-broken.png` |
| 16 실패만 다시 실행 | 통과 | 고장 상태 전체 실행 뒤 가짜 API를 회복으로 바꾸고 "실패만 다시 실행"을 눌렀습니다. 새 실행은 26개입니다(실패 24 + 오류 1 + 앞 요청 `login` 1). 기록 순서는 `login pass`, `me pass`, `주문 목록 pass`입니다. `error`는 `missing-var` 1개뿐입니다. | `12-S4-rerun-failed.png` |
| 17 새 실패 / 복구 | 통과 | 위 재실행에서 `▲ 복구`는 `auth/me.http#1`, `auth/me.http#2`, `items/items.http#1`에만 붙었습니다. 이어서 회복 전체 실행(표시 0건, 앞 실행에서 이미 통과) → 고장 전체 실행에서 `▼ 새 실패`가 같은 3개에만 붙었습니다. 다시 회복 전체 실행을 하자 `▲ 복구`가 같은 3개에만 붙었고 결과 칸에도 보입니다. 모두 `dev` 환경입니다. | `12-S4-rerun-failed.png`, `17-recovered-full.png`, `17-new-fail.png`, `17-recovered-mark-fullrun.png` |
| 18 좁은 창 | 통과 | `Emulation.setDeviceMetricsOverride`로 너비 800px. `탐색`, `요청`, `결과` 탭(`role=tab`)이 생기고 처음에는 탐색 칸만 보입니다. 탭을 누를 때마다 해당 칸만 보입니다. 탭에서 → 키로도 바뀝니다. 탐색에서 요청 이름을 누르면 결과 탭으로 넘어갑니다. 1000px로 넓히면 탭 막대가 사라지고 세 칸이 모두 보입니다. | `18-narrow-0.png`, `18-narrow-nav.png`, `18-narrow-req.png`, `18-narrow-res.png` |

## 하위 항목

### 기준 4: 실행 단위 5종

| 단위 | 판정 | 확인 내용 |
| --- | --- | --- |
| 요청 하나 | 통과 | `smoke.http`의 `health` 상세 → "▶ 이 요청 실행" → `요청: health`, 통과 1 |
| 파일 | 통과 | `me.http` 체크 → "선택한" 실행 → `파일: auth/me.http`, 3개(토큰이 없어 `me`, `orders`는 `error`, 설계 7장대로) |
| 폴더 | 통과 | `expect` 체크 → "선택한" 실행 → `폴더: expect`, 28개(통과 7, 실패 21) |
| 태그 | 통과 | `smoke` → "보이는 요청 모두 실행 (3개)" → `태그: smoke`, 3개 통과 |
| 전체 | 통과 | 체크와 태그 없이 "보이는 요청 모두 실행 (55개)" → `전체`, 55개 |

### 기준 6: `@expect` 형식

실행 기록 JSON의 `assertions`(expected, actual)와 UI 결과 칸의 표(결과, 검증, 기대값, 실제값)로 확인했습니다.

| 형식 | 판정 | 실패 예 (기대값 / 실제값) |
| --- | --- | --- |
| `status` 숫자, `Nxx` | 통과 | `201` / `200`, `4xx` / `200` |
| `header` `exists`, `not exists`, `==`, `contains` | 통과 | `exists` / `(없음)`, `not exists` / 실제 id, `== "2"` / `1`, `contains "xml"` / `application/json; charset=utf-8` |
| `json` `exists`, `not exists`, `==`, `!=`, `>`, `<`, `>=`, `<=`, `contains`, `size ==` | 통과 | 10종 모두 실패 쪽 판정과 값 표시(예: `size == 4` / `size 3`). 통과 쪽에서 `true`, `false`, `null`, `2.5`, `$["name"]`도 통과 |
| `body contains` | 통과 | `contains "zzz"` / `포함하지 않음: {...}` |
| `time` `<`, `<=` | 통과 | `< 100 ms` / `305 ms`. 통과 쪽 `< 2000`, `<= 5000` |
| 암묵 검증 | 통과 | `status < 400 (암묵 검증)` 옆에 "암묵 검증" 표시. `< 400` / `404`(실패), `< 400` / `200`(통과) |
| 여러 검증 중 일부 실패 | 통과 | 실패한 `json $.total == 99`(`== 99` / `3`)가 표 맨 위에 있고, 통과 3개가 그 아래에 있음 |

### 기준 12: 시나리오

| ID | 판정 | 클릭 수 | 확인 내용 |
| --- | --- | --- | --- |
| S1 | 통과 | 2 | 서버는 `--env` 없이 띄웠고 기본 표시는 `dev`입니다(`/api/envs`의 `default:null`). 준비: `staging` 선택 → 새로 고침 → `staging` 유지. 절차: 태그 `smoke`(1) → "보이는 요청 모두 실행 (3개)"(2) → 요약 `● 통과 3 · ✕ 실패 0 · ⚠ 오류 0 · – 건너뜀 0 · 0.1초`, "마지막 실행 (staging)", 환경 `staging` 유지 |
| S2 | 통과 | 2 | 고장 상태 전체 실행 직후. 요약의 `✕ 실패 24`(1) → 트리에 실패 요청만 남음 → `me`(2) → 결과 칸에 `status 200` 기대 `200` / 실제 `500`, `json $.name == "kit-user"` 기대 / 실제 `(없음)`. 메모 입력을 마치고 1,027ms 뒤 "✓ 저장됨". 새로 고친 뒤 `me`를 다시 열어도 메모가 그대로 있음 |
| S3 | 통과 | 3 | "☰ 실행 기록"(1) → 실행 `2026-12-18 10:21:48`(2) → "⬇ 리포트 내려받기"(3) → 내려받기 이벤트 발생, `httpdeck-report-331a899c.html` 저장. 이때 실행 기록은 5개 |
| S4 | 통과 | 1 | 가짜 API를 회복으로 바꾸고, 결과 화면 아래쪽 "↻ 실패만 다시 실행"(1) → 실패·오류 25개와 `login`이 다시 실행됨. 결과 `통과 4 · 실패 21 · 오류 1` |

S2 기록 메모: 처음 시도에서 검증자가 선택자를 잘못 써서 폴더 행을 눌렀습니다. 필터를 끈 뒤 위 순서(실패 수 → `me`)로 다시 했고, 클릭 수는 다시 한 순서로 셌습니다.

### 기준 13: 화면 상태 7종

| 상태 | 판정 | 확인 내용 | 캡처 |
| --- | --- | --- | --- |
| `.http` 파일 없음 | 통과 | 빈 폴더로 `serve`. 트리와 가운데 칸에 폴더 경로 `.../verify-superpowers-review/empty-kit`와 ".http 파일이 없습니다", "이 폴더(하위 폴더 포함)에 .http 파일을 두고 “다시 읽기”를 누르세요." | `13-empty-folder.png` |
| 환경 파일 없음 | 통과 | 환경 파일을 지운 키트 복사본으로 `serve`. 환경 선택의 유일한 항목이 "환경 없음"이고, "환경 파일이 없습니다. <경로> 에 http-client.env.json (비밀값은 http-client.private.env.json)을 만드세요." | `13-no-env.png` |
| 파싱 오류 | 통과 | 트리의 `misc`, `broken.http`, 오류 요청 2개에 `⚠ 파싱 오류`. 상세에 `⚠ 파싱 오류 misc/broken.http:8`과 원인 `@expect 오류: json 연산자는 ... 입니다: json $.status ~~ "ok"`, "이 요청은 실행할 수 없습니다." 실행 버튼은 비활성(`disabled=true`) | `13-parse-error.png` |
| 정의되지 않은 변수 | 통과 | 치환 미리보기에서 `{{undefinedVar}}`가 `<mark class="missing" title="정의되지 않은 변수">`로 강조됨. 위에 "정의되지 않은 변수: undefinedVar" | `13-missing-var.png` |
| 실행 중 | 통과 | `slow` 태그 실행. 진행 막대(`<progress max="3" value="1">`), "1 / 3", "실행 중: 느린 요청 3초 (두 번째)", 실행 버튼 자리에 "■ 중지". 중지하자 "중지된 실행 (dev): 통과 1 · 건너뜀 2" | `13-running.png`, `13-running-stopped.png` |
| 서버 연결 끊김 | 통과 | 화면을 연 채 `serve`를 끄자 아무 조작 없이 화면 위에 "⚠ 서버에 연결할 수 없습니다. serve 가 실행 중인지 확인하세요."와 "다시 시도" 버튼(`role=alert`)이 나타남. 서버가 꺼진 동안 다시 시도를 누르면 안내가 남아 있음. 서버를 다시 켜자 아무 조작 없이 안내가 사라짐(`#conn-banner` 숨김 확인). 이때 캡처는 브라우저 창 문제로 찍히지 않음 | `13-disconnected.png` |
| 결과 없음 | 통과 | 실행 기록이 없는 상태에서 `health`를 선택. 오른쪽 칸에 "아직 실행하지 않았습니다" | `13-no-result.png` |

## 이전 검증(`verify-superpowers.md`, `817442b`)과 비교한 회귀

- 회귀는 없습니다. 이전 18/18과 같이 18/18입니다.
- 같은 절차의 수치가 이전과 같습니다. 전체 실행 `통과 28 · 실패 24 · 오류 1 · 건너뜀 2`, 재실행 26개, `복구`·`새 실패` 대상 3개, S1~S4 클릭 수 2·2·3·1, 메모 저장 1,027ms, 트리까지 Tab 22번입니다.
- 달라진 점(회귀 아님)
  - 테스트 수가 38개에서 58개로 늘었습니다.
  - Host·Origin 검사가 생겼습니다. `Host: evil.example:18122`의 `GET /api/envs`와 `Origin: http://evil.example`의 `POST /api/reload`는 403입니다. 브라우저에서 `http://127.0.0.1:18122/`와 `http://localhost:18122/`는 둘 다 막히지 않았습니다.
  - 키보드: 이전 검증은 실행 버튼까지 Shift+Tab을 썼습니다. 이번에는 Tab만으로 결과 칸과 아래쪽 막대를 지나 위쪽 막대의 실행 버튼까지 갑니다.
  - 중지 동작: 이전 빌드는 진행 중인 요청이 끝날 때까지 기다린 뒤 멈췄습니다. 이번 빌드는 1 / 3에서 중지하자 진행 중이던 두 번째 3초 요청도 `건너뜀`이 되었고, 전체 4.1초에 `통과 1 · 건너뜀 2`로 끝났습니다. 설계 10.4(남은 요청은 `skipped`) 안의 차이입니다.
- 이전에 적은 작은 문제는 그대로 남아 있습니다(아래 첫 항목).

## 완료 기준 밖 관찰

- 작은 문제(이전과 같음): 파싱 오류 요청 `broken.http` "파싱 오류 1"의 상세에서 검증 목록이 "암묵 검증: status < 400 (@expect 가 없을 때)"로 나옵니다. 잘못된 `@expect`를 버린 뒤 검증이 없는 요청처럼 보여 줍니다. 실행 버튼이 비활성이라 결과에는 영향이 없지만, 원래 선언과 다른 검증을 보여 줍니다.
- 비교 기준은 같은 환경의 바로 앞 실행입니다. 범위가 달라도 같습니다. "실패만 다시 실행"(26개) 직후의 회복 상태 전체 실행에는 `복구` 표시가 없습니다. 앞 실행에서 이미 통과했기 때문이며 설계 10.5와 맞습니다.
- 그 밖에 기능 버그는 찾지 못했습니다.

## 키트 문제

- `expect/pass.http` 16행 `header content-type contains JSON`: 헤더 값을 대소문자 구분 없이 비교한다고 가정합니다. 설계는 헤더 이름만 대소문자를 구분하지 않는다고 정합니다. 이 구현은 값을 대소문자 구분으로 비교해 이 검증 하나만 실패합니다(기대 `contains "JSON"`, 실제 `application/json; charset=utf-8`). 그래서 `--tag stable`은 종료 코드 1입니다. 지시대로 기준 11은 `smoke`(0)와 고장 상태 `regress`(1)로 판정했고, 기준 6 판정에도 이 검증을 넣지 않았습니다.
- 키트 README는 `broken.http`의 첫 오류를 7행이라고 적었지만 실제로는 8행입니다. 구현은 `misc/broken.http:8`로 바르게 표시합니다.
- S1 준비 "dev를 고른 뒤 새로 고침"은 서버가 기본으로 `dev`를 보이면 아무것도 증명하지 못합니다. 그래서 `staging`으로 환경 기억을 확인했습니다.

## 검증 방법 메모

- CLI 실행(기준 11)은 키트 복사본을 하나 더 만들어(`kit-cli`) 했습니다. 그래서 CLI 기록이 UI 상태에 섞이지 않았습니다.
- 검증 도중 브라우저 창 크기가 584×312로 줄었습니다. 그래서 `03-env-staging-localhost.png`는 좁은 화면(탭 모드)으로 찍혔고, 그 뒤 스크린샷 몇 장은 시간 초과로 찍히지 않았습니다. 이후 55개 상세 검사는 `Emulation.setDeviceMetricsOverride`로 1180px을 고정하고 했습니다.
- 이전 검증 보고서 `verify-superpowers.md`는 위 판정을 모두 마친 뒤에 읽었습니다.
- 검증이 끝난 뒤 가짜 API(18121)와 `serve`(18122)를 껐고, ego-browser 작업 공간을 닫았습니다. `pgrep -fl 'httpdeck.jar|FakeApi'` 결과 남은 프로세스는 없고, 18121·18122에서 듣는 프로세스도 없습니다.
