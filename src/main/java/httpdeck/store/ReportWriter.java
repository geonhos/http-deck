package httpdeck.store;

import httpdeck.assertion.AssertionResult;
import httpdeck.env.Masker;
import httpdeck.json.Json;
import httpdeck.json.JsonException;
import httpdeck.parse.Header;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** Builds the single-file HTML report. Every value is HTML-escaped; nothing is loaded from outside. */
public final class ReportWriter {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final Map<String, String> LABELS = Map.of(
            "pass", "● 통과", "fail", "✕ 실패", "error", "▲ 오류", "skipped", "○ 건너뜀", "pending", "… 대기");

    private ReportWriter() {
    }

    public static String label(String status) {
        return LABELS.getOrDefault(status, status);
    }

    @SuppressWarnings("unchecked")
    /** @param masker applied again to pretty-printed response bodies, whose decoded strings may reveal escaped secrets */
    public static String write(RunRecord rec, Map<String, Object> comparison, Masker masker) {
        Map<String, Object> byRequest = (Map<String, Object>) comparison.getOrDefault("byRequest", Map.of());
        StringBuilder h = new StringBuilder();
        synchronized (rec) {
            Map<String, Long> c = rec.counts();
            h.append("<!DOCTYPE html>\n<html lang=\"ko\">\n<head>\n<meta charset=\"utf-8\">\n")
                    .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                    .append("<title>http-deck 리포트 ").append(esc(rec.id)).append("</title>\n<style>\n").append(CSS).append("</style>\n</head>\n<body>\n");
            h.append("<h1>http-deck 실행 리포트</h1>\n<table class=\"meta\">\n");
            row(h, "실행 ID", rec.id);
            row(h, "환경", rec.env == null ? "환경 없음" : rec.env);
            row(h, "범위", rec.scope);
            row(h, "시작 시각", TIME.format(rec.startedAt.atZone(ZoneId.systemDefault())));
            row(h, "걸린 시간", String.format("%.1f초", rec.durationMs / 1000.0));
            row(h, "상태", rec.state);
            Object prev = comparison.get("previousRunId");
            row(h, "비교한 직전 실행", prev == null ? "없음" : prev.toString());
            h.append("</table>\n");

            h.append("<h2>요약</h2>\n<p class=\"summary\">")
                    .append("<span class=\"s-pass\">통과 ").append(c.get("pass")).append("</span> · ")
                    .append("<span class=\"s-fail\">실패 ").append(c.get("fail")).append("</span> · ")
                    .append("<span class=\"s-error\">오류 ").append(c.get("error")).append("</span> · ")
                    .append("<span class=\"s-skipped\">건너뜀 ").append(c.get("skipped")).append("</span> · ")
                    .append(String.format("%.1f초", rec.durationMs / 1000.0)).append("</p>\n");

            h.append("<h2>실패 목록</h2>\n");
            List<ResultEntry> failed = rec.results.stream().filter(r -> r.status.equals("fail") || r.status.equals("error")).toList();
            if (failed.isEmpty()) {
                h.append("<p>실패한 요청이 없습니다.</p>\n");
            } else {
                h.append("<table class=\"list\">\n<tr><th>상태</th><th>요청</th><th>위치</th><th>원인</th></tr>\n");
                for (ResultEntry r : failed) {
                    h.append("<tr><td class=\"s-").append(esc(r.status)).append("\">").append(esc(label(r.status)))
                            .append(compareBadge(byRequest.get(r.requestId))).append("</td>")
                            .append("<td><a href=\"#r").append(r.index).append("\">").append(esc(r.name)).append("</a></td>")
                            .append("<td><code>").append(esc(r.file + ":" + r.line)).append("</code></td><td>");
                    if (r.error != null) {
                        h.append(esc(r.error));
                    }
                    for (AssertionResult a : r.assertions) {
                        if (!a.passed()) {
                            h.append("<div><code>").append(esc(a.text())).append("</code> 기대값: <code>")
                                    .append(esc(a.expected())).append("</code> 실제값: <code>").append(esc(a.actual())).append("</code></div>");
                        }
                    }
                    h.append("</td></tr>\n");
                }
                h.append("</table>\n");
            }

            h.append("<h2>QA 메모</h2>\n");
            List<ResultEntry> noted = rec.results.stream().filter(r -> r.note != null && !r.note.isBlank()).toList();
            if (noted.isEmpty()) {
                h.append("<p>메모가 없습니다.</p>\n");
            } else {
                h.append("<ul>\n");
                for (ResultEntry r : noted) {
                    h.append("<li><a href=\"#r").append(r.index).append("\">").append(esc(r.name)).append("</a>: <span class=\"note\">")
                            .append(esc(r.note)).append("</span></li>\n");
                }
                h.append("</ul>\n");
            }

            h.append("<h2>요청별 상세</h2>\n");
            for (ResultEntry r : rec.results) {
                detail(h, r, byRequest.get(r.requestId), masker);
            }
            h.append("</body>\n</html>\n");
        }
        return h.toString();
    }

    private static void detail(StringBuilder h, ResultEntry r, Object badge, Masker masker) {
        h.append("<section class=\"req\" id=\"r").append(r.index).append("\">\n<h3><span class=\"s-").append(esc(r.status)).append("\">")
                .append(esc(label(r.status))).append("</span>").append(compareBadge(badge)).append(' ').append(esc(r.name)).append("</h3>\n");
        h.append("<p class=\"loc\"><code>").append(esc(r.requestId)).append("</code> · <code>").append(esc(r.file + ":" + r.line)).append("</code>");
        if (r.timeMs != null) {
            h.append(" · ").append(r.timeMs).append(" ms");
        }
        h.append("</p>\n");
        if (r.error != null) {
            h.append("<p class=\"error\">").append(esc(r.error)).append("</p>\n");
        }
        for (String w : r.warnings) {
            h.append("<p class=\"warn\">경고: ").append(esc(w)).append("</p>\n");
        }
        if (!r.assertions.isEmpty()) {
            h.append("<table class=\"list\"><tr><th>결과</th><th>검증</th><th>기대값</th><th>실제값</th></tr>\n");
            r.assertions.stream().sorted((a, b) -> Boolean.compare(a.passed(), b.passed())).forEach(a ->
                    h.append("<tr><td class=\"").append(a.passed() ? "s-pass\">● 통과" : "s-fail\">✕ 실패").append("</td><td><code>")
                            .append(esc(a.text())).append("</code>").append(a.implicit() ? " (암묵 검증)" : "")
                            .append("</td><td><code>").append(esc(a.expected())).append("</code></td><td><code>")
                            .append(esc(a.actual())).append("</code></td></tr>\n"));
            h.append("</table>\n");
        }
        if (r.request != null) {
            h.append("<details><summary>요청: ").append(esc(r.request.method())).append(' ').append(esc(r.request.url())).append("</summary>\n<pre>");
            headers(h, r.request.headers());
            if (r.request.body() != null) {
                h.append('\n').append(esc(r.request.body()));
            }
            h.append("</pre></details>\n");
        }
        if (r.response != null) {
            h.append("<details><summary>응답: ").append(r.response.status());
            if (r.response.truncated()) {
                h.append(" (본문이 256 KB에서 잘렸습니다)");
            }
            h.append("</summary>\n<pre>");
            headers(h, r.response.headers());
            h.append('\n').append(esc(masker.mask(prettyIfJson(r.response.body())))).append("</pre></details>\n");
        }
        if (r.note != null && !r.note.isBlank()) {
            h.append("<p class=\"note\">QA 메모: ").append(esc(r.note)).append("</p>\n");
        }
        h.append("</section>\n");
    }

    private static void headers(StringBuilder h, List<Header> headers) {
        for (Header x : headers) {
            h.append(esc(x.name())).append(": ").append(esc(x.value())).append('\n');
        }
    }

    private static String compareBadge(Object badge) {
        if ("newFail".equals(badge)) {
            return " <span class=\"badge\">새 실패</span>";
        }
        if ("recovered".equals(badge)) {
            return " <span class=\"badge\">복구</span>";
        }
        return "";
    }

    private static String prettyIfJson(String body) {
        String t = body == null ? "" : body.trim();
        if (t.startsWith("{") || t.startsWith("[")) {
            try {
                return Json.pretty(Json.parse(t));
            } catch (JsonException ignored) {
                // not JSON: show as is
            }
        }
        return body == null ? "" : body;
    }

    private static void row(StringBuilder h, String k, String v) {
        h.append("<tr><th>").append(esc(k)).append("</th><td>").append(esc(v)).append("</td></tr>\n");
    }

    public static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static final String CSS = """
            :root { color-scheme: light dark; --fg: #1d1d1f; --bg: #fff; --muted: #666; --line: #ddd;
              --pass: #1a7f37; --fail: #c62828; --error: #b26a00; --skip: #666; }
            @media (prefers-color-scheme: dark) { :root { --fg: #eee; --bg: #1e1e1e; --muted: #aaa; --line: #444;
              --pass: #4caf50; --fail: #ef5350; --error: #ffb74d; --skip: #aaa; } }
            body { font-family: -apple-system, system-ui, sans-serif; color: var(--fg); background: var(--bg); margin: 2rem; line-height: 1.5; }
            table { border-collapse: collapse; margin: .5rem 0; }
            th, td { border: 1px solid var(--line); padding: .25rem .5rem; text-align: left; vertical-align: top; }
            .meta th { color: var(--muted); font-weight: normal; }
            pre { background: rgba(127,127,127,.12); padding: .5rem; overflow-x: auto; white-space: pre-wrap; word-break: break-all; }
            code { font-family: ui-monospace, Menlo, monospace; }
            .s-pass { color: var(--pass); } .s-fail { color: var(--fail); } .s-error { color: var(--error); } .s-skipped { color: var(--skip); }
            .summary { font-size: 1.2rem; }
            .badge { border: 1px solid currentColor; border-radius: 4px; padding: 0 .3rem; font-size: .85em; }
            .req { border-top: 1px solid var(--line); padding-top: .5rem; margin-top: 1rem; }
            .loc { color: var(--muted); margin: 0; }
            .error { color: var(--error); } .warn { color: var(--error); }
            .note { white-space: pre-wrap; }
            """;
}
