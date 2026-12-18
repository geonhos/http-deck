# http-deck 검증 결과: plain-review

| 항목 | 값 |
| --- | --- |
| 브랜치와 커밋 | `feat/http-deck-plain-review`, `0a0ffa8` (fix: harden http-deck after two review rounds) |
| 검증 대상 | `git archive 0a0ffa8`로 내보낸 깨끗한 사본 (`scratchpad/verify-plain-review`) |
| JDK | `JAVA_HOME=/opt/homebrew/opt/openjdk` (JDK 27.0.1.1) |
| 포트 | FakeApi `18111`, `serve --port 18112` |
| 기능 통과 (1~11) | 11 / 11 |
| UX 통과 (12~18) | 7 / 7 |
| 빌드·테스트 | 성공. 테스트 62개 중 62개 통과, 0개 실패 (7.3초) |
| `확인 불가` 항목 | 없음 |
| 이전 검증(`verify-plain.md`, `4c65402`) 대비 회귀 | 없음 |

검증 방법은 `docs/COMPARISON.md` 3~4장과 `docs/comparison/kit/`을 따랐습니다.
키트는 `scratchpad/pr-kit`에 복사했고 환경 파일의 `baseUrl`을 `18111`로 바꿨습니다.
키트와 구현은 고치지 않았습니다.
아래에서 `scratchpad/`는 `/private/tmp/claude-501/s/667121531221/scratchpad/`를 줄인 것입니다.
이 폴더는 임시 폴더라서 지워질 수 있습니다.
오래 남는 근거는 이 문서와 `docs/comparison/captures/plain-review/`의 캡처입니다.

이 빌드는 Host와 Origin 헤더를 검사합니다.
화면은 `http://127.0.0.1:18112/`로 열었고, `http://localhost:18112/`도 정상으로 열렸습니다.
검증 중 막힌 요청은 없었습니다.
참고로 `Host: evil.example`인 `GET /api/envs`와 `Origin: http://evil.example`인 `POST /api/reload`는 403을 받았습니다.

## 빌드와 테스트

```
export JAVA_HOME=/opt/homebrew/opt/openjdk
./build.sh   # 종료 코드 0, dist/httpdeck.jar 111,755바이트
./test.sh    # 종료 코드 0, "테스트 62개 중 62개 통과, 0개 실패 (7.3초)"
```

## 기준별 판정

| 기준 | 판정 | 근거 | 캡처 |
| --- | --- | --- | --- |
| 1 빌드 | 통과 | `./build.sh` 종료 코드 0, `dist/httpdeck.jar` 생성 | - |
| 2 테스트 | 통과 | `./test.sh` 종료 코드 0, 62/62 통과 | - |
| 3 트리, 태그, 환경 | 통과 | 트리는 폴더 → 파일 → 요청 순서이고 이름순입니다(`auth`, `expect`, `items`, `misc`, `smoke.http`). 태그 `smoke`만 고르면 요청 3개가 보이고 버튼이 "보이는 요청 모두 실행 (3개)"입니다. `regress`를 더하면 6개(OR)로 바뀝니다. 둘 다 끄면 55개로 돌아옵니다. `staging`을 고르면 미리보기 제목이 "환경: staging"으로 바뀝니다. `staging`으로 실행한 기록 `4b6540`의 URL은 `http://localhost:18111/health`, `/auth/login`, `/list`입니다. | `01-initial.png`, `03-tag-smoke.png` |
| 4 단위별 실행 | 통과 | 아래 "하위 항목" 참고. 다섯 단위 모두 실행됐고 실행 기록의 `total`이 기대값과 같습니다. | `04-file-run.png`, `04-folder-run.png`, `12-S1-summary.png`, `15-full-run-broken.png` |
| 5 `@capture` | 통과 | 회복 상태 `regress` 실행(`9e24bf`)에서 `login`의 `captures`는 `token = tok-2c1c…`입니다. 이어서 `me`와 `주문 목록`이 `Authorization: Bearer tok-2c1c…`(같은 값)로 보내졌습니다. 둘 다 200을 받고 통과했습니다. 고장 상태에서는 `me`가 401이 아닌 500을 받았습니다. 토큰이 전달됐다는 뜻입니다. | `12-S4-rerun-recovered.png` |
| 6 모든 `@expect` | 통과 | 아래 "하위 항목" 참고. `expect/` 28개 요청의 검증마다 기대값과 실제값이 있습니다. `pass.http`의 실패 1건은 키트 문제입니다("키트 문제" 1). | `06-multi-fail-top.png`, `06-implicit.png`, `12-S2-2-expected-actual.png` |
| 7 비밀값 | 통과 | `KITSECRET` 검색 결과는 모두 0건입니다. 대상은 `.httpdeck/runs/`의 18개 파일(UI 10개, CLI 8개), 내려받은 리포트, CLI `--report` 리포트, CLI 출력 8개, `serve` 로그 3개입니다. 화면은 `secrets.http`, `login`, `precedence.http`를 열고 텍스트와 `outerHTML`을 검색했습니다. 화면에는 `X-Api-Key: ***`, `"password": "***"`, `X-Tier: ***`가 보입니다. `/echo`가 되돌려 준 헤더와 본문도 `"***"`입니다. | `07-r_misc_secrets_http_1.png`, `07-r_auth_login_http_1.png`, `07-r_misc_precedence_http_1.png` |
| 8 파싱 오류 | 통과 | 전체 실행(`f06aa9`)에서 `broken.http`의 오류 2건은 `건너뜀`입니다. 정상 요청 3건(`앞의`, `뒤의`, `마지막`)은 `통과`입니다. 전체 실행의 `오류`는 `missing-var` 1건, `건너뜀`은 `broken.http`의 2건뿐입니다. | `15-tree-statuses-fullrun.png` |
| 9 기록과 메모 | 통과 | UI 실행마다 `pr-kit/.httpdeck/runs/<시각>-<id>.json`이 생겼습니다. S2에서 입력한 메모 "S2 메모: 세션 저장소 고장 확인"이 `20261218-102137-f06aa9.json`에 있습니다. | `12-S2-3-memo-saved.png` |
| 10 리포트 | 통과 | S3에서 내려받은 `httpdeck-report-20261218-102137-f06aa9.html`(91,001바이트)을 새 탭에서 열었습니다. 열기 전에 그 탭에 `Network.emulateNetworkConditions(offline)`을 켰습니다. 파일에는 `src`, `<link>`, `<script>`가 없고 스타일 시트는 안쪽 하나뿐입니다. 파일 안의 `http://` 문자열은 모두 요청 URL 글자입니다. 화면이 정상으로 나왔고 요약, 실패 목록, 요청별 상세, QA 메모가 있습니다. | `10-report-offline.png` |
| 11 종료 코드 | 통과 | 고장 상태: `--tag smoke` 0, `--tag regress` 1, `--tag negative` 1, 태그 없는 전체 1, `--tag secret` 0. 회복 상태: `--tag regress` 0, `--tag smoke` 0. `--tag stable`은 1이 나왔고 키트 문제 1 때문입니다. | - |
| 12 S1~S4 | 통과 | 아래 "하위 항목" 참고 | `12-S*.png` |
| 13 화면 상태 7종 | 통과 | 아래 "하위 항목" 참고 | `13-*.png` |
| 14 키보드 | 통과 | 새로 고친 화면에서 키보드만 썼습니다. Tab 22번으로 트리 첫 노드(`pr-kit`)에 갑니다. ↓로 `auth`에 가서 ←를 누르면 접히고(73 → 66행) →를 누르면 펼쳐집니다(73행). ↓ 71번으로 `GET health`에 갑니다. Space를 누르면 체크되고 버튼이 "선택한 1개 실행"으로 바뀝니다. Enter를 누르면 가운데 칸에 `health` 상세가 열립니다. Shift+Tab 21번으로 실행 버튼에 간 뒤 Enter를 누르면 "선택한 1개" 실행이 끝납니다(통과 1). | `14-keyboard-detail.png`, `14-keyboard-run.png` |
| 15 상태 표시 | 통과 | 트리: `● 통과`, `✕ 실패`, `! 오류`, `– 건너뜀`, `⚠ 파싱 오류`. 요약: `● 통과 28 · ✕ 실패 24 · ! 오류 1 · – 건너뜀 2 · 14.5초`. 모든 상태에 기호와 글자가 색과 함께 있습니다. 예: `! 오류`는 `rgb(240, 160, 80)`입니다. | `15-full-run-broken.png`, `15-tree-statuses-fullrun.png`, `15-tree-statuses.png` |
| 16 실패만 다시 실행 | 통과 | 고장 상태 전체 실행(`f06aa9`) 뒤 회복으로 바꾸고 "실패만 다시 실행"을 눌렀습니다. 새 실행 `de1720`의 범위는 "실패만 다시 실행 (26개)"입니다(실패 24 + 오류 1 + `login`). `rerunOf`는 `f06aa9`입니다. 결과 순서는 `login` pass, `me` pass, `주문 목록` pass입니다. 재실행한 `me`와 `주문 목록`은 `error`가 아닌 `pass`입니다. | `12-S4-rerun-recovered.png` |
| 17 새 실패 / 복구 | 통과 | 복구: `de1720`의 `compare`는 `auth/me.http#1`, `auth/me.http#2`, `items/items.http#1`의 `recovered` 3건뿐입니다. 트리에도 이 3건에만 "▲ 복구"가 붙었습니다. 새 실패: 이전 검증과 달리 전체 실행이 아닌 `regress` 태그 실행으로 확인했습니다. 회복 상태 `regress`(`9e24bf`: 통과 4) 뒤 고장 상태 `regress`(`a5aeaa`: 통과 1, 실패 3)를 같은 `dev`로 했습니다. 트리에서 `me`, `주문 목록`, `항목 목록`에만 "▼ 새 실패"가 붙고 `login`에는 붙지 않았습니다. | `12-S4-rerun-recovered.png`, `17-new-failure.png` |
| 18 좁은 창 | 통과 | 넓은 창(1168px)에서는 세 칸이 모두 보이고 탭이 없습니다. 800px(`Emulation.setDeviceMetricsOverride`)에서는 탭 3개(탐색, 요청, 결과)가 생기고 칸은 하나만 보입니다. 탐색 탭은 태그와 트리, 요청 탭은 `me` 상세, 결과 탭은 결과 칸을 보여 줍니다. 899px은 탭, 900px은 세 칸입니다. | `18-narrow-initial.png`, `18-narrow-tab-explore.png`, `18-narrow-tab-request.png`, `18-narrow-tab-result.png` |

## 하위 항목

### 기준 4: 실행 단위

| 단위 | 방법 | 실행 기록 범위 | 요청 수 | 판정 |
| --- | --- | --- | --- | --- |
| 요청 하나 | `health` 상세의 "이 요청만 실행" | `요청: health` (`b97bcd`) | 1 | 통과 |
| 파일 | `me` 상세의 "이 파일 실행" | `파일: auth/me.http` (`d41191`) | 3 (통과 1, 오류 2) | 통과 |
| 폴더 | 트리 `expect` 폴더 체크 → "선택한 28개 실행" | `선택한 28개` (`f8765e`) | 28 (통과 7, 실패 21) | 통과 |
| 태그 | 태그 `smoke` → "보이는 요청 모두 실행 (3개)" | `태그: smoke` (`4b6540`) | 3 | 통과 |
| 전체 | 루트 `pr-kit` 체크 → "선택한 55개 실행" | `선택한 55개` (`f06aa9`) | 55 | 통과 |

전체 단위는 이전 검증과 다르게 루트 체크박스로 실행했습니다.
그래서 범위가 "전체"가 아닌 "선택한 55개"로 남았습니다.
선택 없이 쓰는 "보이는 요청 모두 실행"은 S1(태그 필터 3개)에서 동작을 확인했습니다.
CLI의 태그 없는 실행도 55개를 실행했고 범위는 "전체"입니다(`326ec0`).
파일 단위의 `me`, `주문 목록` 오류는 정상입니다.
그 실행에는 `login`이 없어서 `{{token}}`이 정의되지 않습니다(DESIGN 7장).

### 기준 6: `@expect` 형식

모든 형식이 판정됐고 기대값과 실제값이 보입니다. 아래는 전체 실행 `f06aa9`의 값입니다.

| 형식 | 통과 쪽 (`pass.http`) | 실패 쪽 (`fail.http`): 기대 / 실제 |
| --- | --- | --- |
| `status` 숫자 | 200 / 200 | 201 / 200 |
| `status` 범위 | 2xx / 200 | 4xx / 200 |
| `header contains` | `contains "json"` / `application/json; charset=utf-8` | `contains "xml"` / 같은 값 |
| `header exists` | 존재 / `c820…` | 존재 / (없음) |
| `header not exists` | 없음 / (없음) | 없음 / `114a…` |
| `header ==` | 1 / 1 | 2 / 1 |
| `json ==` (숫자, 문자열, true, false, null, 실수, `$["name"]`) | 모두 통과 | 11 / 10 |
| `json !=` | `!= "admin"` / `"kit"` | `!= "kit"` / `"kit"` |
| `json >`, `<`, `>=`, `<=` | 모두 통과 | `> 3` / 3, `< 3` / 3, `>= 4` / 3, `<= 2` / 3 |
| `json exists`, `not exists` | 통과 | 존재 / (없음), 없음 / `"kit"` |
| `json contains` | `contains "ki"` / `"kit"` | `contains "zzz"` / `"kit"` |
| `json size ==` | `size == 3` / `size 3` | `size == 4` / `size 3` |
| `body contains` | `contains "alpha"` / 포함함 | `contains "zzz"` / "포함하지 않음: {본문}" |
| `time <`, `<=` | `< 2000ms` / 0ms, `<= 5000ms` / 0ms | `< 100ms` / 305ms |
| 암묵 검증 | "status < 400 (암묵 검증)" `< 400` / 200 | 같은 표시, `< 400` / 404 |
| 여러 검증 중 일부 실패 | - | 실패한 `json $.total == 99`(99 / 3)가 표 맨 위, 통과 3건이 그 아래 |
| 헤더 이름 대소문자 | `header content-type …`이 값을 찾음 | - |

### 기준 12: 시나리오

| ID | 판정 | 클릭 수 | 근거 | 캡처 |
| --- | --- | --- | --- | --- |
| S1 | 통과 | 2 | 서버 기본값이 `dev`라서 지시대로 `staging`으로 기억을 확인했습니다. `staging`을 고르고 새로 고친 뒤에도 `staging`이 남았습니다(`localStorage`의 `…:env` = `"staging"`). 태그 `smoke`(1) → "보이는 요청 모두 실행 (3개)"(2) 뒤 아래쪽 막대에 "마지막 실행 (staging, 태그: smoke): ● 통과 3 · ✕ 실패 0 · ! 오류 0 · – 건너뜀 0 · 0.1초"가 나왔습니다. 환경은 `staging` 그대로입니다. | `12-S1-staging-after-reload.png`, `12-S1-summary.png` |
| S2 | 통과 | 2 (메모 칸 포커스까지 3) | 고장 상태 전체 실행 직후입니다. 요약의 "✕ 실패 24"(1)를 누르면 "상태 필터: ✕ 실패"가 걸리고 트리에 실패 요청만 남습니다. 첫 실패 `me`(2)를 누르면 `status 200`: 200 / 500, `json $.name == "kit-user"`: "kit-user" / (없음)이 보입니다. 메모 칸을 누르고(3) 입력하면 입력 뒤 1,028ms에 "저장됨"이 나왔습니다. 새로 고친 뒤 같은 요청을 열면 메모가 그대로 있습니다. | `12-S2-1-filter-fail.png`, `12-S2-2-expected-actual.png`, `12-S2-3-memo-saved.png`, `12-S2-4-memo-after-reload.png` |
| S3 | 통과 | 3 | 실행 기록이 5개일 때 했습니다. "실행 기록"(1) → `2026-12-18 10:21:37` 행(2) → 대화 상자의 "리포트 내려받기"(3) 순서입니다. `httpdeck-report-20261218-102137-f06aa9.html`(91,001바이트)이 내려받아졌습니다. | `12-S3-1-history.png`, `12-S3-2-run-selected.png` |
| S4 | 통과 | 1 | FakeApi를 `recovered`로 바꾸고 아래쪽 막대의 "실패만 다시 실행"을 한 번 눌렀습니다. 실패했던 요청 24건, 오류 1건, `login`이 다시 실행됐습니다. `me`, `주문 목록`, `항목 목록`이 "▲ 복구"로 바뀌었습니다. | `12-S4-rerun-recovered.png` |

### 기준 13: 화면 상태

| 상태 | 판정 | 관찰 | 캡처 |
| --- | --- | --- | --- |
| `.http` 파일 없음 | 통과 | 빈 폴더 `scratchpad/pr-empty-kit`으로 `serve`했습니다. 왼쪽 칸에 폴더 경로와 ".http 파일이 없습니다"가 나옵니다. | `13-empty-folder.png` |
| 환경 파일 없음 | 통과 | 환경 선택이 "환경 없음"(비활성)입니다. 안내는 "환경 파일이 없습니다. 필요한 파일: http-client.env.json, http-client.private.env.json (위치: …/pr-kit-noenv)"입니다. | `13-no-env.png` |
| 파싱 오류 | 통과 | 트리의 `broken.http`에 "⚠ 파싱 오류 2", 해당 요청 2개에 "⚠ 파싱 오류"가 붙습니다. 상세에는 "misc/broken.http:8 잘못된 @expect: json 검증의 연산자를 알 수 없습니다: ~~ \"ok\""가 나옵니다. 두 번째 오류는 `misc/broken.http:18`, "@capture 형식은 '변수 = $.경로'입니다: token $.token"입니다(`/api/tree`). | `13-parse-error.png` |
| 정의되지 않은 변수 | 통과 | 치환 미리보기에 `<mark class="undef">{{undefinedVar}} ⚠undefinedVar</mark>` 강조가 있습니다. 위에 "⚠ 정의되지 않은 변수: undefinedVar — 실행하면 오류가 됩니다"가 나옵니다. | `13-missing-var.png` |
| 실행 중 | 통과 | `slow` 태그 실행 중 `<progress value=1 max=3>`, "1 / 3 실행 중: 느린 요청 3초 (두 번째)"가 보입니다. 실행 버튼은 "중지"로 바뀝니다. 8초 요청 중에 "중지"를 누르면 "중지됨", 통과 2, 건너뜀 1이 됩니다. 이전 검증(통과 1, 건너뜀 2)과 다른 것은 중지를 누른 시점 차이입니다. | `13-running.png`, `13-stopped.png` |
| 서버 연결 끊김 | 통과 | 화면을 연 채 `serve`를 종료했습니다. 아무 조작 없이 맨 위에 "⚠ 서버에 연결할 수 없습니다"와 "다시 시도" 버튼이 나왔습니다. `serve`를 다시 띄우자 누르기 전에 화면이 스스로 다시 연결됐습니다. 그래서 "다시 시도" 클릭 자체는 확인하지 못했습니다. 통과 조건(안내와 버튼)은 충족합니다. | `13-disconnected.png` |
| 결과 없음 | 통과 | 실행 전 `health`를 고르면 오른쪽 칸에 "아직 실행하지 않았습니다"가 나옵니다. | `13-no-result.png` |

## 이전 검증(`verify-plain.md`) 대비

판정을 모두 마친 뒤 `verify-plain.md`(커밋 `4c65402`, 18/18)를 읽고 비교했습니다.

### 회귀

없습니다. 18개 기준과 하위 항목(4, 6, 12, 13)이 모두 같은 결과입니다.

### 달라진 점

1. 테스트가 51개에서 62개로 늘었습니다. 모두 통과합니다.
2. Host와 Origin을 검사합니다. 다른 Host와 Origin은 403을 받습니다. `127.0.0.1`과 `localhost`는 막히지 않았습니다.
3. 서버 연결이 끊긴 뒤 `serve`를 다시 띄우면 화면이 스스로 다시 연결합니다. 이전 검증은 "다시 시도"를 눌러 복구했습니다.
4. 이전 검증의 "기준 밖에서 본 점" 4(보이지 않는 "다시 시도" 버튼이 DOM 맨 앞)는 키보드 순서에 나타나지 않았습니다. 첫 Tab은 환경 선택으로 갑니다.

검증 절차의 차이도 적습니다.
전체 단위를 루트 체크박스로 실행했고, 새 실패를 `regress` 태그 실행 두 번으로 확인했습니다.
판정에 주는 영향은 없습니다.

## 기준 밖에서 본 점

판정에는 넣지 않았습니다.

1. 결과 칸은 지금 보이는 실행(재실행이면 원래 실행까지)의 결과만 보여 줍니다. 이전 검증의 1번과 같습니다.
   예를 들어 키보드 확인용으로 `health` 하나만 실행했습니다.
   그 뒤 `me`를 고르면 이전 전체 실행 결과가 있는데도 "아직 실행하지 않았습니다"가 나옵니다.
2. 트리의 상태 표시는 결과 칸과 기준이 다르게 보였습니다.
   마지막 실행이 `health` 하나일 때 트리에는 `health ● 통과`와 함께 `slow` 실행의 상태 3건이 남아 있었습니다.
   같은 때 `me`, `login`, `missing-var`에는 상태가 없었습니다(`note-tree-vs-result.png`).
   새로 고치기 전에는 `slow` 실행이 마지막인데도 `me ✕ 실패`, `missing-var ! 오류`가 트리에 남아 있었습니다.
   그때 `me`의 결과 칸이 무엇을 보여 줬는지는 확인하지 않았습니다.
   화면을 연 동안 본 실행의 상태가 트리에 쌓이고, 새로 고치면 줄어드는 것으로 보입니다. 원인은 확인하지 않았습니다.
3. 태그 필터를 켜도 폴더·파일 옆 개수는 전체 기준입니다(이전 검증 2번과 같음).
4. 체크박스로 폴더를 실행하면 실행 기록 범위가 폴더 이름이 아닌 "선택한 28개"로 남습니다(이전 검증 3번과 같음).

## 키트 문제

지시대로 아래 문제를 같은 방식으로 적용했습니다. 키트는 고치지 않았습니다.

1. `expect/pass.http` 16행 `# @expect header content-type contains JSON`은 헤더 값의 대소문자 무시까지 요구합니다.
   DESIGN 6장은 헤더 이름만 대소문자를 구분하지 않는다고 정합니다.
   이 구현은 이름 `content-type`으로 값을 찾았고, `contains "JSON"`은 `application/json; charset=utf-8`에서 실패했습니다.
   그래서 `pass.http`의 `header contains, exists, not exists, ==` 요청과 `stable` 태그는 항상 실패합니다.
   전체 실행 실패 수는 23이 아닌 24입니다(`fail.http` 20 + `regress` 3 + 이 1건).
2. 위 1 때문에 `--tag stable`은 0이 아닌 1입니다.
3. 키트 README는 `broken.http`의 첫 오류를 7행이라고 적었지만 실제 줄은 8행입니다. 구현이 보여 준 `:8`이 맞습니다.
4. COMPARISON S1의 준비 "한 번 `dev` 환경을 고른 뒤 새로 고침"은 기본 환경이 `dev`라서 기억을 확인하지 못합니다. `staging`으로 확인했습니다.
5. 기준 11에서 `smoke`는 0, 고장 상태 `regress`는 1을 기대값으로 썼습니다.

## 실행한 명령과 정리

- UI 실행 순서: `smoke`(staging) → 요청 하나 → 파일 → 폴더 → 전체(고장, 루트 체크) → 실패만 다시 실행(회복) → `regress`(회복) → `regress`(고장) → `slow`(중지) → 키보드 단일 실행.
- CLI 출력은 `scratchpad/pr-cli-*.out`에 남겼습니다. 대상은 고장 상태의 `smoke`, `regress`, `stable`, `negative`, `secret`(+`--report`), 전체와 회복 상태의 `regress`, `smoke`입니다.
- 화면 상태 확인용으로 빈 폴더(`pr-empty-kit`)와 환경 파일을 지운 복사본(`pr-kit-noenv`)을 같은 포트 18112로 차례로 띄웠습니다.
- 끝난 뒤 FakeApi(18111)와 모든 `serve`(18112)를 종료했고 두 포트가 비어 있음을 확인했습니다. 연 브라우저 탭은 모두 닫았습니다.
