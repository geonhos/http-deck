# http-deck 검증 키트

`docs/DESIGN.md`와 `docs/COMPARISON.md` 6장 기준의 검증 입력입니다. 구현 결과에 맞추지 않고 설계 문서만 따릅니다.

## 가짜 API

```
export JAVA_HOME=/opt/homebrew/opt/openjdk
$JAVA_HOME/bin/java FakeApi.java            # 기본 포트 18080
$JAVA_HOME/bin/java FakeApi.java 18090      # 포트 변경
```

- 처음 상태는 `broken`(고장)입니다. 상태는 프로세스 메모리에만 있어서 재시작하면 `broken`으로 돌아갑니다.
- 상태 확인: `curl http://127.0.0.1:18080/admin/state`
- 고장 → 회복: `curl -X POST "http://127.0.0.1:18080/admin/state?mode=recovered"`
- 회복 → 고장: `curl -X POST "http://127.0.0.1:18080/admin/state?mode=broken"`
- 포트를 바꾸면 환경 파일의 `baseUrl`도 바꿉니다. 예: `sed -i '' 's/18080/18090/g' http-client.env.json`
- 엔드포인트: `POST /auth/login`, `GET /me`와 `GET /orders`(토큰 필요), `GET /items`(상태에 따라 다름), `GET /catalog`(항상 같음), `GET /list`(최상위 배열), `GET /slow?ms=`, `ANY /echo`(요청 헤더와 본문을 돌려줌), `GET /redirect`(302), `GET /status/{코드}`, `GET /health`

고장 상태에서 달라지는 응답: `/me`는 500, `/orders`는 빈 목록, `/items`는 항목 2개이고 첫 id가 99입니다. `/me`와 `/orders`는 로그인 `@capture` 토큰이 있어야 401을 벗어납니다.

## 환경과 비밀값

- `http-client.env.json`: `$shared`, `dev`, `staging` (둘 다 `http://127.0.0.1:18080`를 가리킴)
- `http-client.private.env.json`: 비밀값
  - 비밀번호 `KITSECRET-PW-7f3a9c`
  - API 키 `KITSECRET-KEY-b41e2d` (`X-Api-Key` 헤더로 보내고, `/echo`가 응답에 되돌려 줌)
- `dev`의 `tier`는 `$shared`(`shared`), 공개(`public-dev`), private(`private-dev`)에 모두 있어 우선순위 확인에 씁니다.
- 비밀값 문자열은 `.http` 파일에 직접 쓰지 않았습니다. `grep -r KITSECRET .`는 private 환경 파일, `FakeApi.java`, 이 README에서만 나와야 합니다. 실행 후에는 `.httpdeck/`도 0건이어야 합니다.

## 태그

| 태그 | 의미 |
| --- | --- |
| `smoke` | 고장과 회복 모두 통과 (`/health`, 로그인, `/list`) |
| `stable` | 고장과 회복 모두 통과 (`expect/pass.http` 등) |
| `regress` | 고장에서 실패, 회복에서 통과 (`/me`, `/orders`, `/items`). 토큰을 얻는 로그인도 이 태그를 달아 단독 실행됩니다. |
| `negative` | 항상 실패 (`expect/fail.http`) |
| `slow` | 3초, 3초, 8초 지연 |
| `syntax`, `precedence`, `secret`, `redirect`, `broken-file`, `missing-var` | 해당 파일 전용 |

## 기준별 매핑 (3~18)

| 기준 | 키트 | 상태 |
| --- | --- | --- |
| 3 트리, 태그 필터, 환경 선택 | 폴더 `auth`, `expect`, `items`, `misc`, 루트 `smoke.http`. 환경 `dev`, `staging` | 아무 상태 |
| 4 단위별 실행 | 요청 하나: `smoke.http`. 파일: `auth/me.http`. 폴더: `expect/`. 태그: `smoke`. 전체: 루트 | 아무 상태 |
| 5 `@capture` | `auth/login.http`의 `token` 저장 → `auth/me.http`가 `Bearer {{token}}`으로 사용 | 회복 상태에서 `me`가 통과 |
| 6 모든 `@expect` | 통과: `expect/pass.http`, 실패: `expect/fail.http`(형식마다 하나씩), 암묵 검증: 두 파일 마지막 요청, 다중 검증 중 일부 실패: `fail.http`의 "여러 검증" | 아무 상태 |
| 7 비밀값 | `misc/secrets.http`(헤더, 본문, 검증 실제값에 비밀값이 되돌아옴), `auth/login.http`. 검색어 `KITSECRET` | 아무 상태, 실행 후 검색 |
| 8 파싱 오류 | `misc/broken.http`: 7행(알 수 없는 연산자), 18행(`@capture`에 `=` 없음)이 오류, 나머지 3개는 정상 | 아무 상태. 전체 실행에서 나머지가 실행됨 |
| 9 기록과 메모 | 아무 실행 후 `.httpdeck/runs/` 확인 | 아무 상태 |
| 10 HTML 리포트 | 실패가 섞인 전체 실행 후 리포트 | 고장 |
| 11 종료 코드 | 아래 참고 | 아래 참고 |
| 12 S1~S4 | S1: `smoke`. S2: 고장 상태 전체 실행. S3: 실행 2회 이상. S4: 고장 실행 후 회복으로 전환 | S4는 고장 → 회복 |
| 13 화면 상태 | 아래 참고 | |
| 14 키보드 | 트리는 전체 키트 | 아무 상태 |
| 15 상태 표시 | pass, fail, `missing-var.http`(error), `broken.http`(skipped) | 전체 실행 |
| 16 실패만 다시 실행 | 고장 상태 전체 실행 → 회복으로 전환 → 실패만 다시 실행. `me`, `orders`가 `{{token}}`을 쓰고, 로그인이 앞 요청으로 같이 실행되어야 `error`가 아님 | 고장 → 회복 |
| 17 새 실패 / 복구 | 복구: 고장 실행 → 회복 실행 시 `regress`(`/me` 등)에 "복구". 새 실패: 회복 실행 → 고장 실행 시 `regress`에 "새 실패". 같은 환경으로 두 번 실행 | 상태 전환 |
| 18 좁은 창 | 아무 화면 | 아무 상태 |

### 기준 11

- 실패 태그: `regress`는 고장에서 실패(종료 코드 1), `negative`는 항상 실패(1).
- 통과 태그: `smoke`와 `stable`은 항상 통과(0). `regress`도 회복 상태에서는 0.
- `smoke`는 로그인을 포함하므로 환경 파일이 필요합니다.

```
java -jar httpdeck.jar run docs/comparison/kit --env dev --tag smoke      # 0
java -jar httpdeck.jar run docs/comparison/kit --env dev --tag regress    # 고장: 1, 회복: 0
java -jar httpdeck.jar run docs/comparison/kit --env dev --tag stable     # 0
```

### 화면 상태 재현 (COMPARISON 4.2)

| 상태 | 재현 |
| --- | --- |
| `.http` 파일 없음 | `mkdir /tmp/empty-kit` 후 그 폴더로 `serve` |
| 환경 파일 없음 | `cp -R docs/comparison/kit /tmp/kit-noenv && rm /tmp/kit-noenv/http-client*.json` 후 `serve /tmp/kit-noenv` |
| 파싱 오류 | `misc/broken.http` (7행, 18행) |
| 정의되지 않은 변수 | `misc/missing-var.http` (`undefinedVar`) |
| 실행 중 | `slow` 태그 실행 (총 14초, "중지" 버튼 확인) |
| 서버 연결 끊김 | 화면을 연 채 `serve` 프로세스 종료 |
| 결과 없음 | 새 실행 기록 없이 요청 선택 (`.httpdeck/` 삭제 후 `serve`) |

## 참고

- `expect/fail.http`, `negative` 태그는 일부러 항상 실패합니다. 전체 실행의 실패 수에 포함됩니다.
- `misc/syntax.http`는 문법 부분 집합(파일 변수, 이어 쓰기, 동적 변수, 파일 본문, 메서드 생략)을 확인합니다. 기능 기준 3~11의 판정에는 쓰지 않습니다.
- 전체 실행의 오류(`error`)는 `missing-var`뿐이어야 하고, 건너뜀(`skipped`)은 `broken.http`의 2개뿐이어야 합니다.
