package httpdeck.store;

import httpdeck.json.Json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Builds a single-file HTML report with inline CSS and no external resources. */
public final class Report {
    private Report() {}

    public static String html(RunRecord run, Map<String, String> compare) {
        Map<String, Object> data = run.toJson();
        List<Map<String, Object>> results = new ArrayList<>();
        for (Object o : Json.asList(data.get("results"))) {
            results.add(Json.asMap(o));
        }
        Map<String, Object> counts = Json.asMap(data.get("counts"));
        StringBuilder sb = new StringBuilder();
        sb.append("<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n<meta charset=\"utf-8\">\n")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                .append("<title>http-deck 리포트 ").append(esc(run.startedText())).append("</title>\n<style>\n")
                .append(CSS).append("</style>\n</head>\n<body>\n");
        sb.append("<h1>http-deck 실행 리포트</h1>\n");
        sb.append("<table class=\"meta\">")
                .append(row("시작 시각", run.startedText()))
                .append(row("환경", run.env == null || run.env.isEmpty() ? "환경 없음" : run.env))
                .append(row("범위", run.scope))
                .append(row("걸린 시간", seconds(run.durationMs)))
                .append(row("실행 상태", stateText(run.state)))
                .append(row("실행 id", run.id))
                .append("</table>\n");

        sb.append("<h2>요약</h2>\n<p class=\"summary\">")
                .append(badge("pass")).append(" ").append(counts.get("pass")).append(" · ")
                .append(badge("fail")).append(" ").append(counts.get("fail")).append(" · ")
                .append(badge("error")).append(" ").append(counts.get("error")).append(" · ")
                .append(badge("skipped")).append(" ").append(counts.get("skipped")).append(" · ")
                .append(esc(seconds(run.durationMs))).append("</p>\n");

        sb.append("<h2>실패 목록</h2>\n");
        List<Map<String, Object>> failures = new ArrayList<>();
        for (Map<String, Object> r : results) {
            String s = (String) r.get("status");
            if ("fail".equals(s) || "error".equals(s)) {
                failures.add(r);
            }
        }
        if (failures.isEmpty()) {
            sb.append("<p>실패한 요청이 없습니다.</p>\n");
        } else {
            sb.append("<ul class=\"failures\">\n");
            for (Map<String, Object> r : failures) {
                sb.append("<li><a href=\"#r").append(r.get("index")).append("\">")
                        .append(badge((String) r.get("status"))).append(" ")
                        .append(esc(str(r.get("name")))).append("</a> <code>")
                        .append(esc(str(r.get("file")))).append(":").append(r.get("line")).append("</code>")
                        .append(compareBadge(compare.get(str(r.get("id")))))
                        .append(" — ").append(esc(firstProblem(r))).append("</li>\n");
            }
            sb.append("</ul>\n");
        }

        sb.append("<h2>요청별 상세</h2>\n");
        for (Map<String, Object> r : results) {
            sb.append(detail(r, compare.get(str(r.get("id")))));
        }
        sb.append("<footer>http-deck이 만든 리포트입니다. 비밀값은 ***로 가렸습니다.</footer>\n</body>\n</html>\n");
        return sb.toString();
    }

    private static String detail(Map<String, Object> r, String cmp) {
        StringBuilder sb = new StringBuilder();
        sb.append("<section class=\"req ").append(esc(str(r.get("status")))).append("\" id=\"r").append(r.get("index")).append("\">\n");
        sb.append("<h3>").append(badge(str(r.get("status")))).append(" ").append(esc(str(r.get("name"))))
                .append(compareBadge(cmp)).append("</h3>\n");
        sb.append("<p class=\"where\"><code>").append(esc(str(r.get("file")))).append(":").append(r.get("line")).append("</code></p>\n");
        sb.append("<p><code>").append(esc(str(r.get("method")))).append(" ").append(esc(str(r.get("url")))).append("</code></p>\n");
        sb.append("<table class=\"meta\">")
                .append(row("응답 코드", r.get("responseCode") == null ? "-" : str(r.get("responseCode"))))
                .append(row("걸린 시간", r.get("timeMs") == null ? "-" : r.get("timeMs") + "ms"))
                .append("</table>\n");
        if (r.get("error") != null) {
            sb.append("<p class=\"error\">").append(esc(str(r.get("error")))).append("</p>\n");
        }
        List<Object> warnings = Json.asList(r.get("warnings"));
        if (warnings != null && !warnings.isEmpty()) {
            sb.append("<ul class=\"warn\">");
            for (Object w : warnings) {
                sb.append("<li>⚠ ").append(esc(str(w))).append("</li>");
            }
            sb.append("</ul>\n");
        }
        List<Object> asserts = Json.asList(r.get("assertions"));
        if (asserts != null && !asserts.isEmpty()) {
            sb.append("<table class=\"asserts\"><thead><tr><th>결과</th><th>검증</th><th>기대값</th><th>실제값</th></tr></thead><tbody>");
            List<Map<String, Object>> sorted = new ArrayList<>();
            for (Object o : asserts) {
                sorted.add(Json.asMap(o));
            }
            sorted.sort((a, b) -> Boolean.compare(Boolean.TRUE.equals(a.get("passed")), Boolean.TRUE.equals(b.get("passed"))));
            for (Map<String, Object> a : sorted) {
                boolean ok = Boolean.TRUE.equals(a.get("passed"));
                String expr = str(a.get("expression")) + (Boolean.TRUE.equals(a.get("implicit")) ? " (암묵 검증)" : "");
                sb.append("<tr class=\"").append(ok ? "ok" : "ng").append("\"><td>").append(ok ? "✓ 통과" : "✕ 실패")
                        .append("</td><td><code>").append(esc(expr)).append("</code></td><td><code>")
                        .append(esc(str(a.get("expected")))).append("</code></td><td><code>")
                        .append(esc(str(a.get("actual")))).append("</code></td></tr>");
            }
            sb.append("</tbody></table>\n");
        }
        String note = str(r.get("note"));
        sb.append("<div class=\"note\"><strong>QA 메모</strong><p>")
                .append(note.isEmpty() ? "<span class=\"muted\">메모 없음</span>" : esc(note).replace("\n", "<br>"))
                .append("</p></div>\n");
        sb.append("<details><summary>보낸 요청</summary><pre>").append(esc(str(r.get("method")))).append(" ")
                .append(esc(str(r.get("url")))).append("\n");
        List<Object> headers = Json.asList(r.get("headers"));
        if (headers != null) {
            for (Object h : headers) {
                List<Object> kv = Json.asList(h);
                sb.append(esc(str(kv.get(0)))).append(": ").append(esc(str(kv.get(1)))).append("\n");
            }
        }
        String body = str(r.get("body"));
        if (!body.isEmpty()) {
            sb.append("\n").append(esc(body));
        }
        sb.append("</pre></details>\n");
        if (r.get("responseCode") != null) {
            sb.append("<details><summary>응답</summary><pre>");
            List<Object> rh = Json.asList(r.get("responseHeaders"));
            if (rh != null) {
                for (Object h : rh) {
                    List<Object> kv = Json.asList(h);
                    sb.append(esc(str(kv.get(0)))).append(": ").append(esc(str(kv.get(1)))).append("\n");
                }
            }
            String rb = str(r.get("responseBody"));
            if (!rb.isEmpty()) {
                sb.append("\n").append(esc(prettyIfJson(rb)));
            }
            if (Boolean.TRUE.equals(r.get("truncated"))) {
                sb.append("\n\n[응답 본문이 256 KB를 넘어 잘렸습니다]");
            }
            sb.append("</pre></details>\n");
        }
        sb.append("</section>\n");
        return sb.toString();
    }

    private static String prettyIfJson(String s) {
        String t = s.trim();
        if (t.startsWith("{") || t.startsWith("[")) {
            try {
                return Json.pretty(Json.parse(t));
            } catch (Json.JsonException ignored) {
                // not JSON
            }
        }
        return s;
    }

    private static String firstProblem(Map<String, Object> r) {
        if (r.get("error") != null) {
            return str(r.get("error"));
        }
        List<Object> asserts = Json.asList(r.get("assertions"));
        if (asserts != null) {
            for (Object o : asserts) {
                Map<String, Object> a = Json.asMap(o);
                if (!Boolean.TRUE.equals(a.get("passed"))) {
                    return a.get("expression") + ": 기대 " + a.get("expected") + ", 실제 " + a.get("actual");
                }
            }
        }
        return "";
    }

    public static String statusText(String s) {
        return switch (s == null ? "" : s) {
            case "pass" -> "● 통과";
            case "fail" -> "✕ 실패";
            case "error" -> "! 오류";
            case "skipped" -> "– 건너뜀";
            case "running" -> "⟳ 실행 중";
            default -> "… 대기";
        };
    }

    private static String badge(String status) {
        return "<span class=\"badge " + esc(status) + "\">" + esc(statusText(status)) + "</span>";
    }

    private static String compareBadge(String cmp) {
        if ("new-fail".equals(cmp)) {
            return " <span class=\"cmp newfail\">▼ 새 실패</span>";
        }
        if ("recovered".equals(cmp)) {
            return " <span class=\"cmp recovered\">▲ 복구</span>";
        }
        return "";
    }

    private static String stateText(String state) {
        return switch (state == null ? "" : state) {
            case "done" -> "완료";
            case "stopped" -> "중지됨";
            default -> "실행 중";
        };
    }

    private static String row(String k, String v) {
        return "<tr><th>" + esc(k) + "</th><td>" + esc(v) + "</td></tr>";
    }

    public static String seconds(long ms) {
        return String.format("%.1f초", ms / 1000.0);
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    public static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '&' -> sb.append("&amp;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static final String CSS = """
            :root { color-scheme: light dark; --fg:#1d1f23; --bg:#ffffff; --muted:#666; --line:#d8dbe0;
              --pass:#1a7f37; --fail:#cf222e; --error:#b35900; --skip:#6e7781; --card:#f6f8fa; }
            @media (prefers-color-scheme: dark) { :root { --fg:#e6e6e6; --bg:#16181c; --muted:#9aa0a6; --line:#33373d;
              --pass:#3fb950; --fail:#ff7b72; --error:#f0a050; --skip:#9aa0a6; --card:#1f2228; } }
            body { font-family: -apple-system, BlinkMacSystemFont, "Apple SD Gothic Neo", "Malgun Gothic", sans-serif;
              color: var(--fg); background: var(--bg); margin: 2rem auto; max-width: 960px; padding: 0 1rem; line-height: 1.5; }
            code, pre { font-family: ui-monospace, Menlo, Consolas, monospace; font-size: 0.9em; }
            pre { background: var(--card); padding: .75rem; overflow-x: auto; white-space: pre-wrap; word-break: break-all; }
            table { border-collapse: collapse; margin: .5rem 0; }
            th, td { border: 1px solid var(--line); padding: .25rem .5rem; text-align: left; vertical-align: top; }
            .meta th { background: var(--card); }
            .asserts { width: 100%; }
            .asserts tr.ng td:first-child { color: var(--fail); font-weight: bold; }
            .asserts tr.ok td:first-child { color: var(--pass); }
            .badge { font-weight: bold; }
            .badge.pass { color: var(--pass); } .badge.fail { color: var(--fail); }
            .badge.error { color: var(--error); } .badge.skipped { color: var(--skip); }
            .cmp { font-size: .8em; border: 1px solid currentColor; border-radius: 4px; padding: 0 .3em; margin-left: .4em; }
            .cmp.newfail { color: var(--fail); } .cmp.recovered { color: var(--pass); }
            section.req { border: 1px solid var(--line); border-radius: 6px; padding: .5rem 1rem; margin: 1rem 0; }
            section.req.fail, section.req.error { border-left: 4px solid var(--fail); }
            .error { color: var(--error); font-weight: bold; }
            .warn { color: var(--error); }
            .note { background: var(--card); padding: .5rem .75rem; border-radius: 4px; }
            .muted { color: var(--muted); }
            footer { margin-top: 2rem; color: var(--muted); font-size: .85em; }
            """;
}
