# http-deck implementation contract

Internal contract shared by backend and UI. `docs/DESIGN.md` stays the source of truth; this file only pins down shapes the design leaves open.

## Layout

```
build.sh                      # javac --release 25 + jar -> dist/httpdeck.jar
test.sh                       # builds, compiles tests, runs httpdeck.testing.TestRunner
src/main/java/httpdeck/{cli,json,parse,env,group,run,assertion,store,web}/
src/main/resources/web/       # index.html, app.css, app.js (no build step)
src/test/java/httpdeck/...    # tests + httpdeck/testing/TestRunner.java
examples/                     # .http files, env files, FakeApi.java
dist/, build/                 # build output (gitignored)
```

- Main class: `httpdeck.cli.Main`. Jar manifest sets it.
- Web resources load from the classpath at `/web/...`.
- No preview features. No external libraries.

## Domain

- Request id: `<path relative to root, '/' separators>#<1-based index in file>`, e.g. `auth/login.http#1`.
- Tree scan skips dot-folders (`.httpdeck`, `.git`, ...) and reads only `*.http`.
- Result status: `pass | fail | error | skipped`. While running, not-yet-run entries are `pending`.
- `skipped` = parse error or unsupported request syntax (WebSocket/gRPC/GraphQL). Response handlers `> {% %}` / `> file.js` and `>> file` only add a warning; the request still runs.
- Unsupported request syntax sets the request's `error` (same `{file, line, message}` shape) and `runnable: false`, but is not listed in `parseErrors` and does not set the file's `hasErrors`.
- Implicit assertion when no `@expect`: `status < 400`, with `implicit: true`.
- Secrets = values from `http-client.private.env.json`. Every output boundary (preview, run JSON, report, CLI output, error messages, response headers/body) replaces each secret value string with `***`.
- Run id: `yyyyMMdd-HHmmss-<6 hex>`. File: `<root>/.httpdeck/runs/<runId>.json`.
- Comparison: previous finished run with the same env, earlier start time. Per request id: prev `pass` -> now `fail|error` = `newFail`; prev `fail|error` -> now `pass` = `recovered`.
- Rerun-failed: take `fail|error` results of the run; add, transitively, the earlier request in that run that last `@capture`s each `{{var}}` they use; run in tree order using the current parsed files.
- One active run at a time. `POST /api/runs` while one runs -> 409 `{error}`.

## API (all JSON, UTF-8; errors are `{"error": "message"}` with 4xx/5xx)

Every request whose `Host` is not `127.0.0.1:<port>`, `localhost:<port>` or `[::1]:<port>` gets 403 `{error}`; so does any non-GET/HEAD request without `Content-Type: application/json` or with an `Origin` other than `http://127.0.0.1:<port>` or `http://localhost:<port>`.

Request ids in paths are `encodeURIComponent`-encoded (`/` -> `%2F`, `#` -> `%23`). The server decodes the raw path segment.

### `GET /api/tree`, `POST /api/reload`
```json
{
  "root": "/abs/path/examples",
  "empty": false,
  "tags": ["auth", "smoke"],
  "parseErrors": [{"file": "broken.http", "line": 3, "message": "..."}],
  "nodes": [
    {"type": "folder", "name": "auth", "path": "auth", "children": [
      {"type": "file", "name": "login.http", "path": "auth/login.http", "hasErrors": false, "children": [
        {"type": "request", "id": "auth/login.http#1", "name": "로그인", "method": "POST",
         "url": "{{baseUrl}}/auth/login", "tags": ["smoke"], "line": 5,
         "runnable": true, "error": null, "warnings": [],
         "lastResult": {"status": "pass", "runId": "...", "index": 0} }
      ]}
    ]}
  ]
}
```
`lastResult` is null if no stored run contains the request; otherwise from the most recent run (any env) that contains it.

### `GET /api/envs`
```json
{"envs": ["dev", "staging"], "publicFile": true, "privateFile": true,
 "requiredFiles": ["http-client.env.json", "http-client.private.env.json"], "defaultEnv": "dev", "warnings": []}
```
`defaultEnv` is the `--env` flag value or null. `warnings` names private variables left unmasked because their value is shorter than 4 characters or `true`/`false`/`null` (values are never included). Digit-only values of 4+ characters are masked where no digit sits on either side.

### `GET /api/requests/{id}?env=dev`
```json
{
  "id": "auth/login.http#1", "name": "로그인", "file": "auth/login.http", "line": 5,
  "tags": ["smoke"], "raw": "### 로그인\n# @tag smoke\nPOST ...",
  "runnable": true, "error": null, "warnings": ["미지원 스크립트: ..."],
  "expects": [{"text": "status 200", "implicit": false}],
  "captures": [{"var": "token", "path": "$.token"}],
  "preview": {"method": "POST", "url": "http://127.0.0.1:8089/auth/login",
              "headers": [{"name": "Content-Type", "value": "application/json"}],
              "body": "{\"password\": \"***\"}"},
  "missingVars": ["token"],
  "captureVars": ["token"]
}
```
- `error` for parse errors: `{"file": "broken.http", "line": 3, "message": "..."}`.
- In `preview`, unresolved variables stay as literal `{{name}}`. `missingVars` lists names not defined anywhere. `captureVars` lists names that a `@capture` in some request supplies at run time (not missing, but unknown until run).
- `missingVars` and `captureVars` only cover variables this request uses. Without `?env=`, the server uses `defaultEnv`.
- When the request has no `@expect`, `expects` is `[{"text": "status < 400", "implicit": true}]`.

### `POST /api/runs`
Body: `{"env": "dev" | null, "ids": ["auth/login.http#1", ...], "scope": "태그: smoke"}` -> `{"runId": "..."}`.
Server orders `ids` by tree order. `scope` is a free label shown in history.

### `GET /api/runs`
`{"runs": [{"id","env","scope","startedAt" (ISO-8601),"durationMs","state","counts":{"pass","fail","error","skipped"}}]}`, newest first. `state`: `running | done | stopped`.

### `GET /api/runs/{id}`
```json
{
  "id": "...", "env": "dev", "scope": "...", "startedAt": "...", "durationMs": 4200,
  "state": "running",
  "progress": {"done": 3, "total": 12, "current": "내 정보 조회"},
  "counts": {"pass": 2, "fail": 1, "error": 0, "skipped": 0},
  "results": [{
    "index": 0, "requestId": "auth/login.http#1", "name": "로그인", "file": "auth/login.http", "line": 5,
    "status": "pass",
    "request": {"method": "POST", "url": "...", "headers": [{"name","value"}], "body": "..."},
    "response": {"status": 200, "headers": [{"name","value"}], "body": "...", "truncated": false} ,
    "timeMs": 35,
    "assertions": [{"text": "status 200", "implicit": false, "passed": true, "expected": "200", "actual": "200"}],
    "error": null,
    "warnings": [],
    "note": ""
  }],
  "comparison": {"previousRunId": "..." , "byRequest": {"auth/login.http#1": "recovered"}}
}
```
`response` is null when no response was received. `comparison.previousRunId` is null when there is none.

### Other
- `POST /api/runs/{id}/rerun-failed` -> `{"runId"}`; 400 if nothing failed.
- `POST /api/runs/{id}/stop` -> `{"ok": true}`. Remaining entries become `skipped`.
- `PUT /api/runs/{id}/results/{index}/note` body `{"note": "..."}` -> `{"ok": true}`. Persists to the run JSON.
- `GET /api/runs/{id}/report` -> `text/html; charset=utf-8`, `Content-Disposition: attachment; filename="httpdeck-<runId>.html"`. Self-contained, no external URLs.
- `GET /` and `/static files` -> web resources. Unknown `/api/*` -> 404 JSON.
