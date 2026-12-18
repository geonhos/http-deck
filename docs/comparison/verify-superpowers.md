# superpowers 구현 검증 결과

| 항목 | 값 |
| --- | --- |
| 브랜치와 커밋 | `feat/http-deck-superpowers`, `817442b` |
| 검증 위치 | `git archive 817442b`로 푼 깨끗한 복사본 (`/private/tmp/claude-501/s/667121531221/scratchpad/verify-superpowers`) |
| JDK | `JAVA_HOME=/opt/homebrew/opt/openjdk` (JDK 27) |
| 가짜 API | 키트 `FakeApi.java`, 포트 18083 |
| `serve` 포트 | 18183 (`--port 18183 --no-open`, CLI가 포트 지정을 지원함) |
| 키트 | 키트 복사본의 `http-client.env.json`에서 `dev`, `staging`의 포트를 18083으로 바꿈. 그 밖의 파일은 바꾸지 않음 |
| 기능 통과 (1~11) | 11 / 11 |
| UX 통과 (12~18) | 7 / 7 |
| 빌드·테스트 | 성공, 테스트 38개 (`38 passed, 0 failed`) |
| `확인 불가` 항목 | 없음 |

캡처는 모두 `docs/comparison/captures/superpowers/`에 있습니다. 아래 표에서는 파일 이름만 적습니다.

## 빌드와 테스트

- `./build.sh`: 종료 코드 0, `빌드 완료: dist/httpdeck.jar`. `dist/httpdeck.jar`는 92,829바이트입니다.
- `./test.sh`: 종료 코드 0, 마지막 줄 `38 passed, 0 failed`. `PASS` 줄도 38개입니다.
- JDK 25 미만에서 멈추는지는 확인하지 못했습니다. `java_home -v 17`이 빈 값을 돌려줘서 `build.sh`가 JDK 27로 대신 빌드했습니다. 완료 기준 밖이라 판정에 넣지 않았습니다.

## 기준별 판정

| 기준 | 판정 | 근거 | 캡처 |
| --- | --- | --- | --- |
| 1 빌드 | 통과 | `./build.sh` 종료 코드 0, `dist/httpdeck.jar` 생성 | - |
| 2 테스트 | 통과 | `./test.sh` 종료 코드 0, 테스트 38개 모두 통과 | - |
| 3 트리, 태그, 환경 | 통과 | 트리가 폴더 → 파일 → 요청 순서이고 이름순입니다(auth, expect, items, misc, smoke.http). 태그 `smoke`만 고르면 실행 버튼이 "보이는 요청 모두 실행 (3개)"입니다. `smoke`와 `negative`를 함께 고르면 23개(3+20, OR)입니다. 검색 `POST`는 4개로 거릅니다. 환경을 `staging`으로 바꾸면 치환 미리보기가 `GET http://localhost:18083/health`로 바뀝니다. | `03-initial.png`, `03-tag-filter.png`, `03-env-staging.png` |
| 4 실행 단위 | 통과 | 하위 항목 5개 모두 통과. 아래 "하위 항목" 참고 | `04-single.png`, `04-file.png`, `04-folder.png`, `12-S1-2.png`, `15-full-run-broken.png` |
| 5 `@capture` | 통과 | 회복 상태 CLI `--tag regress` 결과는 `통과 4 · 실패 0`이고 종료 코드 0입니다. `me`, `orders`가 `login`이 저장한 `token`으로 200을 받았습니다. UI의 "실패만 다시 실행"에서도 `login` 다음 `me`, `orders`가 `pass`입니다. | `12-S4-1.png` |
| 6 모든 `@expect` | 통과 | 형식 6종 모두 판정하고 기대값과 실제값을 보여 줍니다. 아래 "하위 항목" 참고 | `12-S2-2.png` |
| 7 비밀값 | 통과 | `KITSECRET`, `7f3a9c`, `b41e2d`로 검색한 결과 모두 0건입니다. 검색 대상: `.httpdeck/runs/` 파일(CLI 실행 7개는 `.httpdeck/`를 지우기 전에, UI 단계 실행 11개는 마지막에 검색), UI에서 내려받은 리포트, CLI `--report` 리포트, 모든 실행의 `/api/runs/{id}/report`, `/api/runs/{id}`, `/api/requests/...`, `/api/tree`, `/api/envs`, CLI 출력 로그 전부, `serve` 로그 3개. 화면 검사에서는 `secrets.http`와 `login`의 상세를 열고 `<details>`를 모두 펼친 뒤 `outerHTML`과 `innerText`를 검색했습니다. 결과는 0건입니다. 치환 미리보기, 보낸 요청, 응답 본문, 검증 실제값에는 `***`가 보입니다(`x-api-key: "***"`, `"password": "***"`). | `07-secrets-detail.png` |
| 8 파싱 오류 | 통과 | CLI와 UI 전체 실행 모두 `broken.http`의 정상 요청 3개는 `통과`, 오류 요청 2개는 `건너뜀`입니다. 전체 결과: `통과 28 · 실패 24 · 오류 1 · 건너뜀 2`. 오류 위치는 `misc/broken.http:8`, `misc/broken.http:18`로 표시됩니다. | `13-parse-error.png`, `15-full-run-broken.png` |
| 9 기록과 메모 | 통과 | 실행할 때마다 `.httpdeck/runs/<시작시각>-<id>.json`이 생깁니다. 예: `20261218-082153-135aa565.json`. 메모 `SP-MEMO-7731 세션 저장소 장애`를 입력하자 이 파일의 `auth/me.http` 결과 `note`에 저장되었습니다. | `12-S2-3-memo-saved.png` |
| 10 리포트 오프라인 | 통과 | 내려받은 `httpdeck-report-135aa565.html`(74,965바이트)을 새 탭에서 열었습니다. 탭에는 `Network.emulateNetworkConditions offline:true`를 걸었고, 같은 탭에서 `http://127.0.0.1:18183/` 접속이 `ERR_INTERNET_DISCONNECTED`로 막히는 것을 먼저 확인했습니다. 리포트는 정상으로 열렸고 스타일시트 1개는 내장입니다. 외부 리소스 요청은 0건입니다. 요약, 실패 목록, QA 메모가 들어 있습니다. 파일 안에 `http(s)` `src`/`href`, `@import`, 외부 `url()`이 없습니다. | `10-report-offline.png` |
| 11 종료 코드 | 통과 | `--tag smoke` 0. 고장 상태 `--tag regress` 1. 회복 상태 `--tag regress` 0. `--tag negative` 1. 전체(고장) 1. `--tag stable`은 1입니다. 키트 문제 때문이며 아래 "키트 문제"에 적었습니다. | - |
| 12 S1~S4 | 통과 | 하위 항목 4개 모두 통과. 아래 "하위 항목" 참고 | `12-S1-*.png`, `12-S2-*.png`, `12-S3-*.png`, `12-S4-*.png` |
| 13 화면 상태 7종 | 통과 | 7종 모두 통과. 아래 "하위 항목" 참고 | `13-*.png` |
| 14 키보드 | 통과 | 새로 고친 뒤 Tab 22번으로 트리 첫 노드(`auth`)에 갑니다. 경로: 환경 → 실행 → 다시 읽기 → 실행 기록 → 검색 → 태그 16개 → 트리. ↓ 5번으로 `me`에 가고, ←는 부모로, ↑↓도 동작합니다. Space로 `me`를 체크하자 버튼이 "선택한 1개 실행"으로 바뀌었습니다. Enter로 가운데 칸에 `me` 상세가 열렸습니다. Shift+Tab 20번으로 실행 버튼에 가서 Enter를 누르자 실행되었습니다(`요청: me`, 토큰이 없어 `오류 1`, 설계 7장대로). 포커스가 있는 `me` 행에 파란 테두리가 보입니다(캡처 `14-keyboard-check-detail.png`). | `14-keyboard-check-detail.png`, `14-keyboard-run.png` |
| 15 상태 표시 | 통과 | 트리에서 `● 통과` 28, `✕ 실패` 24, `⚠ 오류` 1, `– 건너뜀` 2(`⚠ 파싱 오류`와 함께)입니다. 아래쪽 요약도 `● 통과 28 · ✕ 실패 24 · ⚠ 오류 1 · – 건너뜀 2`로 아이콘과 글자를 함께 씁니다. | `15-full-run-broken.png` |
| 16 실패만 다시 실행 | 통과 | 고장 상태 전체 실행 뒤 가짜 API를 회복으로 바꾸고 "실패만 다시 실행"을 눌렀습니다. 새 실행은 26개입니다(실패 24 + 오류 1 + 앞 요청 `login` 1). `/api/runs/afa072a5`의 결과 순서는 `login pass`, `me pass`, `주문 목록 pass`입니다. `me`, `orders`는 `error`가 아닙니다. | `12-S4-1.png` |
| 17 새 실패 / 복구 | 통과 | 위 재실행에서 `▲ 복구`는 `auth/me.http#1`, `auth/me.http#2`, `items/items.http#1`에만 붙었습니다. API `compare`도 이 3개만 `recovered`입니다. 이어서 회복 상태 전체 실행 → 고장으로 전환 → 전체 실행을 했습니다(모두 `dev`). `▼ 새 실패`는 같은 3개에만 붙었습니다. 트리 전체에서 "새 실패" 3건, "복구" 0건입니다. 결과 칸에도 `▼ 새 실패`가 보입니다. | `12-S4-1.png`, `17-recovered-full.png`, `17-new-fail.png`, `17-new-fail-detail.png` |
| 18 좁은 창 | 통과 | 너비 800px에서 `탐색`, `요청`, `결과` 탭(`role=tab`)이 생깁니다. 탭을 누를 때마다 해당 칸만 보이고(너비 800), 나머지 두 칸은 숨습니다. `aria-selected`도 맞게 바뀝니다. 탐색 탭에서 요청 이름을 누르면 결과 탭으로 넘어갑니다. | `18-narrow-0.png`, `18-narrow-tab1.png`, `18-narrow-tab2.png`, `18-narrow-tab3.png`, `18-narrow-select-request.png` |

## 하위 항목

### 기준 4: 실행 단위 5종

| 단위 | 판정 | 확인 내용 |
| --- | --- | --- |
| 요청 하나 | 통과 | `health` 체크 → "선택한 1개 실행" → `요청: health`, 1개. 상세의 "▶ 이 요청 실행" 버튼도 있음 |
| 파일 | 통과 | `me.http` 체크 → "선택한 3개 실행" → `파일: auth/me.http`, 3개(토큰이 없어 `me`, `orders`는 `error`, 설계 7장대로) |
| 폴더 | 통과 | `expect` 체크 → "선택한 28개 실행" → `폴더: expect`, 28개 |
| 태그 | 통과 | `smoke` → "보이는 요청 모두 실행 (3개)" → `태그: smoke`, 3개 통과 |
| 전체 | 통과 | 체크와 태그 없이 "보이는 요청 모두 실행 (55개)" → `전체`, 55개 |

### 기준 6: `@expect` 형식

UI 결과 칸의 표(결과, 검증, 기대값, 실제값)로 확인했습니다. `pass.http` 8개와 `fail.http` 20개를 모두 열었습니다.

| 형식 | 판정 | 실패 예 (기대값 / 실제값) |
| --- | --- | --- |
| `status` 숫자, `Nxx` | 통과 | `201` / `200`, `4xx` / `200` |
| `header` `exists`, `not exists`, `==`, `contains` | 통과 | `exists` / `(없음)`, `not exists` / 실제 id, `== "2"` / `1`, `contains "xml"` / `application/json; charset=utf-8` |
| `json` `exists`, `not exists`, `==`, `!=`, `>`, `<`, `>=`, `<=`, `contains`, `size ==` | 통과 | 10종 모두 실패 쪽 판정과 값 표시. 통과 쪽에서 `true`, `false`, `null`, `2.5`, `$["name"]`도 통과 |
| `body contains` | 통과 | `contains "zzz"` / `포함하지 않음: {...}` |
| `time` `<`, `<=` | 통과 | `< 100 ms` / `301 ms`. 통과 쪽 `< 2000`, `<= 5000` |
| 암묵 검증 | 통과 | `status < 400 (암묵 검증)`: `< 400` / `404`(실패), `< 400` / `200`(통과) |
| 여러 검증 중 일부 실패 | 통과 | 실패한 `json $.total == 99`(`== 99` / `3`)가 표 맨 위에 있고, 통과 3개가 그 아래에 있음 |

### 기준 12: 시나리오

| ID | 판정 | 클릭 수 | 확인 내용 |
| --- | --- | --- | --- |
| S1 | 통과 | 2 | 준비: `staging` 선택 → 새로 고침 → `staging` 유지 확인. `dev` 선택 → 새로 고침 → `dev` 유지. 서버는 `--env` 없이 띄웠습니다(`/api/envs`의 `default:null`). 절차: 태그 `smoke`(1) → 실행(2) → 요약 `통과 3 · 실패 0 · 오류 0 · 건너뜀 0 · 0.1초`, 환경 `dev` 유지 |
| S2 | 통과 | 2 | 고장 상태 전체 실행 직후. 요약의 `✕ 실패 24`(1) → 트리에 실패 요청만 남음 → `me`(2) → 결과 칸에 `status 200` 기대 `200` / 실제 `500`이 보임. 메모 입력을 마치고 1,027ms 뒤 "✓ 저장됨". 새로 고친 뒤 `me`를 다시 열어도 메모가 그대로 있음 |
| S3 | 통과 | 3 | "☰ 실행 기록"(1) → 실행 `2026-12-18 08:21:53`(2) → "⬇ 리포트 내려받기"(3) → 내려받기 이벤트 발생, `httpdeck-report-135aa565.html` 저장. 이때 실행 기록은 5개 |
| S4 | 통과 | 1 | 가짜 API를 회복으로 바꾸고 새로 고친 결과 화면에서 아래쪽 "↻ 실패만 다시 실행"(1) → 실패·오류 25개와 `login`이 다시 실행됨. 결과 `통과 4 · 실패 21 · 오류 1` |

### 기준 13: 화면 상태 7종

| 상태 | 판정 | 확인 내용 | 캡처 |
| --- | --- | --- | --- |
| `.http` 파일 없음 | 통과 | 빈 폴더로 `serve`. 트리와 가운데 칸에 폴더 경로 `/private/tmp/.../sp-empty-kit`와 ".http 파일이 없습니다", "이 폴더(하위 폴더 포함)에 .http 파일을 두고 “다시 읽기”를 누르세요." | `13-no-http-files.png` |
| 환경 파일 없음 | 통과 | 환경 파일을 지운 키트 복사본으로 `serve`. 환경 선택이 "환경 없음"(비활성)이고, "환경 파일이 없습니다. <경로> 에 http-client.env.json (비밀값은 http-client.private.env.json)을 만드세요." | `13-no-env.png` |
| 파싱 오류 | 통과 | 트리의 `misc`, `broken.http`, 오류 요청 2개에 `⚠ 파싱 오류`. 상세에 `⚠ 파싱 오류 misc/broken.http:8`과 원인 `@expect 오류: json 연산자는 ... 입니다: json $.status ~~ "ok"`, "이 요청은 실행할 수 없습니다." 실행 버튼은 비활성. 두 번째 오류는 `misc/broken.http:18`, `@capture 형식은 '변수 = $.경로' 입니다` | `13-parse-error.png`, `13-parse-error-2.png` |
| 정의되지 않은 변수 | 통과 | 치환 미리보기에서 `{{undefinedVar}}`가 `<mark class="missing">`으로 강조됨(빨간 배경과 점선 테두리). 위에 "정의되지 않은 변수: undefinedVar" | `13-missing-var.png` |
| 실행 중 | 통과 | `slow` 태그 실행. 진행 막대(`<progress max=3 value=2>`), "2 / 3", "실행 중: 느린 요청 8초 (중지 버튼 확인용)", 실행 버튼 자리에 "■ 중지". 0/3일 때 중지하면 진행 중인 요청이 끝난 뒤(약 3초) 멈추고 남은 2개는 `건너뜀` | `13-running.png`, `13-running-stopped.png` |
| 서버 연결 끊김 | 통과 | 화면을 연 채 `serve`를 끄자, 아무 조작 없이 약 2초 뒤 화면 위에 "⚠ 서버에 연결할 수 없습니다. serve 가 실행 중인지 확인하세요."와 "다시 시도" 버튼이 나타남. 서버가 꺼진 동안 다시 시도를 누르면 안내가 남아 있음. 서버를 다시 켜자 안내가 스스로 사라짐 | `13-disconnected.png`, `13-reconnected.png` |
| 결과 없음 | 통과 | `.httpdeck/`를 지우고 `serve`를 다시 켠 뒤 `health`를 선택. 오른쪽 칸에 "아직 실행하지 않았습니다" | `13-no-result.png` |

## 완료 기준 밖 관찰

- 설계 6장 "암묵 검증" 표시: 지켰습니다. 결과 표에 `status < 400 (암묵 검증)`과 "암묵 검증" 표시가 붙습니다. 요청 칸의 검증 목록에는 "암묵 검증: status < 400 (@expect 가 없을 때)"가 나옵니다. CLI 출력도 `status < 400 (암묵 검증)`입니다.
- 작은 문제: 파싱 오류 요청 `broken.http` "파싱 오류 1"의 상세에서 검증 목록이 "암묵 검증: status < 400"으로 나옵니다. 잘못된 `@expect`를 버린 뒤 검증이 없는 요청처럼 보여 주는 것입니다. 이 요청은 실행되지 않으므로 결과에는 영향이 없지만, 원래 선언과 다른 검증을 보여 줍니다.
- 중지는 진행 중인 요청이 끝날 때까지 기다린 뒤 멈춥니다. 설계는 "남은 요청은 `skipped`"만 정하므로 위반은 아닙니다.
- 비교 기준은 같은 환경의 바로 앞 실행입니다. 범위가 다른 실행이어도 마찬가지입니다. 예를 들어 "실패만 다시 실행"(26개) 직후의 회복 상태 전체 실행에서는 `복구` 표시가 하나도 없었습니다. 앞 실행에서 이미 통과했기 때문이며 설계 10.5와 맞습니다.
- 그 밖에 기능 버그는 찾지 못했습니다. 키트의 `syntax.http`(파일 변수, URL 이어 쓰기, HTTP 버전, 메서드 생략, 동적 변수, 파일 본문)와 `precedence.http`, `redirect.http`도 모두 통과했습니다.

## 키트 문제

- `expect/pass.http` 16행 `header content-type contains JSON`: 헤더 값을 대소문자 구분 없이 비교한다고 가정합니다. 설계는 헤더 이름만 대소문자를 구분하지 않는다고 정합니다. 이 구현은 값을 대소문자 구분으로 비교해 이 검증 하나만 실패합니다(기대 `contains "JSON"`, 실제 `application/json; charset=utf-8`). 그래서 `--tag stable`은 종료 코드 1입니다. 지시대로 기준 11은 `smoke`(0)와 고장 상태 `regress`(1)로 판정했습니다. 기준 6 판정에도 이 검증을 넣지 않았습니다.
- 키트 README는 `broken.http`의 첫 오류를 7행이라고 적었지만 실제로는 8행입니다. 구현은 `misc/broken.http:8`로 바르게 표시합니다.
- S1 준비 "dev를 고른 뒤 새로 고침"은 서버가 기본으로 `dev`를 보이면 아무것도 증명하지 못합니다. 이 구현도 `--env` 없이 띄우면 첫 환경인 `dev`를 보입니다. 그래서 `staging`으로 환경 기억을 먼저 확인했습니다.
- 키트 README는 `dev`와 `staging`이 둘 다 `http://127.0.0.1:18080`을 가리킨다고 적었지만, `staging`은 `http://localhost:18080`입니다. 포트를 바꿀 때 `sed 's/18080/.../g'`로 둘 다 바뀌므로 검증에는 영향이 없습니다.

## 검증 방법 메모

- 키트 복사본에서 `FakeApi.java`를 다른 폴더로 옮겨 실행했습니다. `.http` 파일이 아니므로 트리와 실행에는 영향이 없습니다.
- 처음 CLI 실행 7개의 기록이 UI 상태(`복구` 표시, 마지막 실행 요약)에 섞였습니다. 그래서 비밀값 검색을 마친 뒤 기록을 따로 복사해 두고 `.httpdeck/`를 지운 다음 `serve`를 다시 켰습니다. UI 판정은 모두 이 깨끗한 상태에서 했습니다.
- 다른 두 검증 보고서(`verify-harness.md`, `verify-plain.md`)는 이 판정을 마칠 때까지 읽지 않았습니다.
- 검증이 끝난 뒤 가짜 API(18083)와 `serve`(18183)를 껐고, ego-browser 작업 공간을 닫았습니다. `pgrep -fl 'httpdeck.jar|FakeApi'` 결과 남은 프로세스는 없습니다.
