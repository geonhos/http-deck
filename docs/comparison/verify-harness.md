# http-deck 검증 결과: harness

| 항목 | 값 |
| --- | --- |
| 대상 | 브랜치 `feat/http-deck-harness`, 커밋 `e0264a5` |
| 검증 위치 | `git archive e0264a5`로 푼 깨끗한 사본 (`/private/tmp/claude-501/s/667121531221/scratchpad/verify-harness`) |
| JDK | `JAVA_HOME=/opt/homebrew/opt/openjdk` (openjdk 27.0.1.1) |
| 포트 | FakeApi `18081`, `serve --port 18181 --no-open` (CLI가 `--port`를 지원함) |
| 키트 | `docs/comparison/kit` 복사본. `http-client.env.json`의 `18080`을 `18081`로 바꿈 |
| 검증 날짜 | 2026-12-17 |
| 기능 통과 (1~11) | 11 / 11 |
| UX 통과 (12~18) | 7 / 7 |
| 빌드·테스트 | 성공. `./build.sh` 종료 코드 0, `./test.sh` 종료 코드 0, 테스트 72개 (통과 72, 실패 0) |
| `확인 불가` 항목 | 없음 |

캡처는 모두 `docs/comparison/captures/harness/`에 있습니다. 아래 표에는 파일 이름만 적습니다.

## 1. 기준별 판정

| 기준 | 판정 | 근거 | 캡처 |
| --- | --- | --- | --- |
| 1 빌드 | 통과 | `./build.sh` 종료 코드 0, "빌드 완료: dist/httpdeck.jar". `dist/httpdeck.jar` 114,343바이트 | - |
| 2 테스트 | 통과 | `./test.sh` 종료 코드 0. 마지막 줄 `Tests: 72, passed: 72, failed: 0` | - |
| 3 트리, 태그 필터, 환경 | 통과 | 트리가 폴더 → 파일 → 요청 순서이고 이름순입니다. 태그 `smoke` 선택 시 3개, `smoke`+`redirect` 선택 시 5개(OR)입니다. `staging`을 고르면 미리보기가 `http://localhost:18081/health`, `dev`를 고르면 `http://127.0.0.1:18081/health`입니다. 고른 환경은 새로 고침 뒤에도 남습니다(`localStorage` `httpdeck.ui`). | `00-initial.png`, `03-tag-filter-or.png`, `03-env-staging.png` |
| 4 단위별 실행 | 통과 | 아래 2.1의 다섯 단위가 모두 실행됩니다. | `04-single.png`, `04-file.png`, `04-folder.png`, `12-S1-2.png`, `12-S2-0-after-full-run.png` |
| 5 `@capture` | 통과 | 회복 상태의 "실패만 다시 실행"에서 `login` 다음 `me`가 `pass`입니다. 고장 상태 실행의 보낸 요청에는 `Authorization: Bearer tok-74ea23cf-…`가 있습니다. 서버가 발급한 토큰이 들어갔습니다. | `12-S2-2.png`, `12-S4-1.png` |
| 6 모든 `@expect` | 통과 | 아래 2.2의 모든 형식이 판정되고, 화면에 기대값과 실제값이 함께 나옵니다. | `12-S2-2.png` |
| 7 비밀값 | 통과 | 아래 2.3. `KITSECRET` 검색 결과는 실행 기록 17개, 리포트 3개, 화면 HTML, API 응답, run 표준 출력, serve 로그에서 모두 0건입니다. | `07-secrets-preview.png`, `07-secrets-result.png` |
| 8 파싱 오류 | 통과 | 트리와 상세에 `misc/broken.http:8`, `misc/broken.http:18`과 원인이 나옵니다. 전체 실행에서 `broken.http`의 1, 3, 5번은 `pass`, 2, 4번은 `skipped`입니다. 나머지 요청도 모두 실행됩니다(55개 중 통과 28, 실패 24, 오류 1, 건너뜀 2). | `13-parse-error.png`, `15-status-tree-summary.png` |
| 9 기록과 메모 | 통과 | 실행할 때마다 `kit/.httpdeck/runs/<시작시각>-<id>.json`이 생깁니다(UI 실행 10개). `20261217-201052-4046f5.json`에 `"note": "VERIFY-MEMO 세션 저장소 500 재현"`이 저장됩니다. | `12-S2-3-memo-saved.png` |
| 10 HTML 리포트 | 통과 | 내려받은 리포트를 새 탭에서 CDP `Network.emulateNetworkConditions offline:true`로 연결을 끊고 `file://`로 열었습니다. 탭 안의 `fetch`는 "Failed to fetch"로 실패해 오프라인이 맞습니다. 그 상태에서 요약, 실패 목록, 요청별 상세가 스타일과 함께 보입니다. 외부 `link`, `script`, `img`는 0개입니다. 메모가 있는 실행의 리포트에는 `VERIFY-MEMO`가 2번 나옵니다. | `10-report-offline.png` |
| 11 종료 코드 | 통과 | 아래 2.4. 실패가 있는 태그는 1, 모두 통과하는 태그는 0입니다. | - |
| 12 S1~S4 | 통과 | 아래 2.5. S1 2번, S2 1번(기대값·실제값 표시까지), S3 3번, S4 1번 | `12-S1-*.png`, `12-S2-*.png`, `12-S3-*.png`, `12-S4-*.png` |
| 13 화면 상태 7종 | 통과 | 아래 2.6. 일곱 상태 모두 정해진 내용을 보여 줍니다. | `13-*.png` |
| 14 키보드 | 통과 | Tab 22번으로 트리에 들어갑니다. 트리는 하나의 Tab 정지점이고 화살표로 움직입니다(↓ 이동, ← 상위, → 하위). Space로 체크하면 실행 버튼이 "선택한 1개 실행"이 됩니다. Enter로 가운데 칸에 상세가 열립니다. 다시 Tab 10번으로 실행 버튼에 가서 Enter를 누르면 실행 `20261217-201508-ab381b`가 끝납니다. 마우스는 쓰지 않았습니다. | `14-keyboard-check-detail.png`, `14-keyboard-run.png` |
| 15 상태 표시 | 통과 | 트리에는 `● 통과`, `✕ 실패`, `! 오류`, `– 건너뜀`, `⚠ 파싱 오류`가 나옵니다. 요약에는 "통과 28 · 실패 24 · 오류 1 · 건너뜀 2 · 14.5초"가 글자로 나옵니다. | `15-status-tree-summary.png` |
| 16 실패만 다시 실행 | 통과 | 고장 상태 전체 실행(`4046f5`) 뒤 회복으로 바꾸고 "실패만 다시 실행"을 눌렀습니다. 새 실행 `bb3feb`의 첫 요청은 실패하지 않았던 `auth/login.http#1`(`pass`)입니다. `me`와 `orders`는 `error`가 아닌 `pass`입니다. | `12-S4-1.png` |
| 17 새 실패 / 복구 | 통과 | 복구: `bb3feb`의 비교 결과는 `auth/me.http#1`, `auth/me.http#2`, `items/items.http#1`만 `recovered`이고 트리에 "복구"가 붙습니다. 새 실패: 회복 상태 전체 실행(`559df9`) 뒤 고장 상태 전체 실행(`ce7285`)에서 같은 세 요청에만 "새 실패"가 붙습니다. 다른 요청에는 표시가 없습니다. | `12-S4-1.png`, `17-new-failure.png` |
| 18 좁은 창 | 통과 | CDP `Emulation.setDeviceMetricsOverride`로 너비를 800px로 바꿨습니다. 세 칸이 "탐색, 요청, 결과" 탭으로 바뀝니다. 탭마다 해당 칸 하나만 보입니다. 탐색 탭에서 요청 이름을 누르면 요청 탭으로 넘어갑니다. 1000px에서는 세 칸이 모두 보입니다. | `18-narrow-0.png`, `18-narrow-req.png`, `18-narrow-result.png`, `18-narrow-after-select.png` |

## 2. 세부 결과

### 2.1 기준 4: 실행 단위 (5/5)

| 단위 | 방법 | 버튼 글자 | 실행 ID와 결과 |
| --- | --- | --- | --- |
| 요청 하나 | `health` 체크 | "선택한 1개 실행" | `20261217-201043-c05c69`, 통과 1 |
| 파일 | `auth/me.http` 체크 | "선택한 3개 실행" | `20261217-201044-67092d`, 통과 1, 오류 2 |
| 폴더 | `expect/` 체크 | "선택한 28개 실행" | `20261217-201045-13faaa`, 통과 7, 실패 21 |
| 태그 | 태그 `smoke` | "보이는 요청 모두 실행 (3)" | `20261217-200958-61d35e`, 통과 3 |
| 전체 | 체크와 필터 없음 | "보이는 요청 모두 실행 (55)" | `20261217-201052-4046f5`, 통과 28, 실패 24, 오류 1, 건너뜀 2 |

파일 단위의 오류 2개는 `me`와 `orders`입니다. 로그인이 범위에 없어 `{{token}}`이 정의되지 않았기 때문입니다. 설계 7장("앞 요청의 `@capture`가 실패해 변수가 없을 때도 `error`")대로 동작했습니다. 앞 요청 자동 포함은 설계 10.4에서 "실패만 다시 실행"에만 해당합니다.

### 2.2 기준 6: `@expect` 형식

`expect/fail.http`는 고장 상태 전체 실행(`4046f5`)에서 확인했습니다. 화면 결과 칸의 표시를 그대로 옮겼습니다.

| 형식 | `fail.http` (실패 판정, 기대값 / 실제값) | `pass.http` (통과 판정) |
| --- | --- | --- |
| `status 201` (숫자) | 실패, 201 / 200 | 통과 (`status 200`) |
| `status 4xx` (범위) | 실패, 4xx / 200 | 통과 (`status 2xx`) |
| `header … contains` | 실패, contains xml / application/json; charset=utf-8 | 통과 (`Content-Type contains json`) |
| `header … exists` | 실패, exists / (없음) | 통과 |
| `header … not exists` | 실패, not exists / 실제 X-Request-Id 값 | 통과 |
| `header … ==` | 실패, 2 / 1 | 통과 (`X-Kit-Version == 1`) |
| `json ==` | 실패, 11 / 10 | 통과 (숫자, 문자열, true, false, null, 2.5, `$["name"]`) |
| `json !=` | 실패, != "kit" / "kit" | 통과 |
| `json >` | 실패, > 3 / 3 | 통과 |
| `json <` | 실패, < 3 / 3 | 통과 |
| `json >=` | 실패, >= 4 / 3 | 통과 |
| `json <=` | 실패, <= 2 / 3 | 통과 |
| `json exists` | 실패, exists / (없음) | 통과 |
| `json not exists` | 실패, not exists / "kit" | 통과 |
| `json contains` | 실패, contains "zzz" / "kit" | 통과 |
| `json size ==` | 실패, size == 4 / 3 | 통과 (`$.items`, 최상위 배열 `$`) |
| `body contains` | 실패, contains "zzz" / 응답 본문 | 통과 |
| `time <` | 실패, < 100 / 302 | 통과 (`time < 2000`) |
| `time <=` | (키트에 실패 예 없음) | 통과 (`time <= 5000`) |
| 암묵 검증 | 실패, < 400 / 404 | 통과, < 400 / 200 |
| 여러 검증 중 일부 실패 | 실패한 `json $.total == 99`가 목록 맨 위, 통과 3개가 그 아래 | - |

예외가 하나 있습니다. `pass.http#3`의 `header content-type contains JSON`은 실패로 판정됩니다(기대값 contains JSON, 실제값 application/json; charset=utf-8). 헤더 이름 `content-type`은 대소문자 구분 없이 찾았습니다. 값 `JSON`과 `json`이 달라서 실패했습니다. 설계 6장은 헤더 이름만 대소문자를 구분하지 않는다고 정합니다. 그래서 이 판정은 설계에 맞습니다. 키트 문제로 4장에 적었습니다.

### 2.3 기준 7: 비밀값 검색

| 대상 | `KITSECRET` 건수 |
| --- | --- |
| `kit/.httpdeck/runs/` (UI 실행 10개) | 0 |
| `kit-cli/.httpdeck/runs/` (`run` 명령 7개) | 0 |
| UI에서 내려받은 리포트 `report-ui.html`, curl로 받은 `report-memo.html`, `run --report`의 `full-report.html` | 0 |
| 화면 `document.documentElement.outerHTML`, `innerText` (`secrets.http` 결과를 연 상태) | 0 |
| `/api/tree`, `/api/envs`, `/api/runs`, `/api/requests/misc/secrets.http#1`, `/api/requests/auth/login.http#1` 응답 | 0 |
| `run` 표준 출력 7개, `serve` 로그 4개 | 0 |

화면에서는 `X-Api-Key: ***`, `"password": "***"`로 가려집니다. 응답 본문에 되돌아온 비밀값(`"x-api-key": "***"`)과 검증 실제값(`"***"`)도 가려집니다.

### 2.4 기준 11: 종료 코드

`kit-cli` 복사본에서 `run`을 실행했습니다.

| 명령 | FakeApi 상태 | 종료 코드 | 기대 |
| --- | --- | --- | --- |
| `run kit-cli --env dev --tag smoke` | 고장 | 0 | 0 |
| `run kit-cli --env dev --tag regress` | 고장 | 1 | 1 |
| `run kit-cli --env dev --tag negative` | 고장 | 1 | 1 |
| `run kit-cli --env dev --tag regress` | 회복 | 0 | 0 |
| `run kit-cli --env dev --report …/full-report.html` | 고장 | 1 | 1 |
| `run kit-cli --env dev --tag stable` | 고장 | 1 | 키트 README는 0 |
| `run kit-cli --env dev --tag smoke --tag stable` | 회복 | 1 | 키트 README는 0 |

`stable`의 1은 `pass.http#3` 하나의 실패 때문입니다(2.2 참고). 실패가 있으면 1을 돌려주는 동작은 설계와 같습니다. 그래서 기준 11은 통과입니다.

### 2.5 기준 12: 시나리오 (4/4)

| ID | 클릭 | 결과 | 캡처 |
| --- | --- | --- | --- |
| S1 | 2번 (태그 `smoke` → "보이는 요청 모두 실행 (3)") | 준비 단계에서 `staging`을 고르고 새로 고치면 `staging`이 남습니다. `dev`를 고르고 새로 고치면 `dev`가 남습니다. 두 번째 클릭 뒤 아래쪽 막대에 "통과 3 · 실패 0 · 오류 0 · 건너뜀 0 · 0.1초"가 나오고 환경은 `dev`입니다. | `12-S1-0-prep.png`, `12-S1-1.png`, `12-S1-2.png` |
| S2 | 1번에 기대값·실제값 표시. 메모 칸 클릭까지 3번 | 고장 상태 전체 실행 뒤 요약의 "실패 24"를 누르면 트리가 실패 요청만 보여 줍니다. 동시에 첫 실패 `me`가 열리고 기대값 200 / 실제값 500이 보입니다. 메모 입력 직후 "저장 대기…", 약 1,030ms 뒤 "저장됨"이 나옵니다. 새로 고친 뒤 `me`를 다시 열어도 메모가 남아 있습니다. | `12-S2-0-after-full-run.png`, `12-S2-1.png`, `12-S2-2.png`, `12-S2-3-memo-saved.png`, `12-S2-4-memo-after-reload.png` |
| S3 | 3번 ("실행 기록" → 실행 항목 → "리포트 내려받기") | 실행 기록이 10개일 때 진행했습니다. `httpdeck-20261217-201338-ce7285.html`(78,937바이트)이 내려받아집니다. | `12-S3-1.png`, `12-S3-2.png`, `12-S3-3.png` |
| S4 | 1번 ("실패만 다시 실행") | FakeApi를 회복으로 바꾼 뒤 눌렀습니다. 실패와 오류였던 요청 25개와 앞 요청 `login`, 모두 26개가 다시 실행됩니다(새 실행 `bb3feb`, 통과 4, 실패 21, 오류 1). 실패 21은 항상 실패하는 `fail.http` 20개와 `pass.http#3`이고, 오류 1은 `missing-var`입니다. | `12-S4-0-before.png`, `12-S4-1.png` |

### 2.6 기준 13: 화면 상태 (7/7)

| 상태 | 재현 | 보인 내용 | 캡처 |
| --- | --- | --- | --- |
| `.http` 파일 없음 | 빈 폴더 `empty-kit`로 `serve` | "폴더: …/verify-harness/empty-kit", ".http 파일이 없습니다" | `13-empty-folder.png` |
| 환경 파일 없음 | 환경 파일을 지운 `kit-noenv`로 `serve` | 환경 선택이 "환경 없음"(비활성), "환경 파일이 없습니다. http-client.env.json, http-client.private.env.json 파일을 만드세요." | `13-no-env.png` |
| 파싱 오류 | `broken.http`의 "파싱 오류 1" 선택 | 트리에 "⚠ 파싱 오류", 상세에 "misc/broken.http:8 @expect 오류: 연산자를 알 수 없습니다: json $.status ~~ "ok"", "실행하면 건너뜀으로 기록됩니다." | `13-parse-error.png` |
| 정의되지 않은 변수 | `missing-var.http` 선택 | 치환 미리보기의 `{{undefinedVar}}`가 `<mark class="miss">`로 강조되고 "정의되지 않은 변수: undefinedVar"가 나옵니다. | `13-missing-var.png` |
| 실행 중 | 태그 `slow` 실행 | `<progress>` 막대, "1 / 3", "실행 중: 느린 요청 3초 (두 번째)", 실행 버튼이 "중지"로 바뀜. "중지"를 누르면 실행 상태가 `stopped`이고 남은 2개가 `skipped`("중지되어 실행하지 않았습니다.")입니다. 전체 실행 중에는 "45 / 55"도 확인했습니다. | `13-running-slow.png`, `13-running-stopped.png`, `13-running-full.png` |
| 서버 연결 끊김 | 화면을 연 채 `serve` 프로세스 종료, 이어서 "다시 읽기" 클릭 | 화면 맨 위에 "서버에 연결할 수 없습니다"와 "다시 시도" 버튼. `serve`를 다시 띄우고 "다시 시도"를 누르면 안내가 사라집니다. | `13-disconnected.png` |
| 결과 없음 | 첫 실행 전 `health` 선택 | 오른쪽 칸에 "아직 실행하지 않았습니다" | `13-no-result.png` |

연결 끊김 안내는 서버 요청이 실패할 때 나옵니다. 이번에는 "다시 읽기"를 눌러 확인했습니다. 아무 조작 없이 저절로 나오는지는 확인하지 않았습니다.

## 3. 기준 밖에서 찾은 문제

1. 암묵 검증 표시 글자가 설계와 다릅니다. 설계 6장은 UI에 "암묵 검증"으로 표시하라고 정합니다. UI는 `status < 400 (기본)`으로 표시합니다(`src/main/resources/web/app.js:434`, `app.js:517`). 리포트는 "(암묵 검증)"으로 맞게 표시합니다(`ReportWriter.java:120`). 기준 6의 조건(판정과 기대값·실제값 표시)은 충족해서 판정을 바꾸지 않았습니다.
2. 변수 누락으로 `error`가 된 요청의 결과 칸에 "보낸 요청" 제목과 치환되지 않은 URL(`…?x={{undefinedVar}}`)이 나옵니다. 바로 위에 "요청을 보내지 않았습니다"가 있어 뜻은 통하지만, 제목이 실제와 다릅니다.
3. 실행이 서버에서 끝난 직후 짧은 동안 실행 버튼이 "중지"로 남습니다. 자동화 스크립트가 이때 버튼을 눌러 새 실행이 시작되지 않았습니다. 사람이 쓸 때는 영향이 작습니다.

## 4. 키트 문제

1. `expect/pass.http` 16행 `# @expect header content-type contains JSON`은 헤더 값의 대소문자도 구분하지 않기를 기대합니다. 설계 6장은 헤더 이름만 대소문자를 구분하지 않는다고 정합니다. 설계대로 구현하면 이 요청은 실패합니다. 그 결과 아래 내용이 키트 README와 다릅니다.
   - `stable` 태그 실행의 종료 코드가 README의 0이 아니라 1입니다.
   - 전체 실행의 실패 수가 23이 아니라 24입니다.
   - "실패만 다시 실행"과 회복 상태 실행에서도 `pass.http#3`이 계속 실패합니다.

   값 `JSON`을 `json`으로 바꾸거나, 값의 대소문자 무시를 설계에 넣어야 합니다. 키트는 고치지 않았습니다.
2. README의 기준 4 매핑은 파일 단위 예로 `auth/me.http`를 듭니다. 이 파일은 `login.http`의 `{{token}}`이 필요해서 파일만 실행하면 `me`와 `orders`가 `error`가 됩니다. 설계대로이지만, 결과를 처음 보는 검증자는 실패로 오해할 수 있습니다. 토큰이 필요 없는 파일을 예로 드는 편이 낫습니다.

## 5. 하지 않은 것

- JDK 25 미만에서 `build.sh`가 멈추는지는 확인하지 못했습니다. 이 Mac에서 `/usr/libexec/java_home -v 17`이 빈 값을 돌려줘, "JAVA_HOME이 설정되지 않았습니다" 오류만 확인했습니다. 버전 거부는 확인하지 못했습니다. 완료 기준 1의 판정에는 필요하지 않습니다.
- `serve examples`(구현의 `examples/`)는 열지 않았습니다. COMPARISON 3장대로 키트로 확인했습니다.
- 브라우저 창 크기는 바꾸지 않고 CDP 화면 크기 에뮬레이션으로 800px를 만들었습니다.
- 사용한 프로세스(FakeApi 18081, `serve` 18181)는 모두 종료했고 ego-browser 작업 공간도 닫았습니다. 커밋하지 않았습니다.
