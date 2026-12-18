package httpdeck.store;

import httpdeck.env.Masker;
import httpdeck.json.Json;
import java.util.List;
import java.util.Map;

/** 외부 파일 없이 열리는 단일 HTML 리포트. */
public final class Report {
    private Report() {}

    private static final Map<String, String> LABEL = Map.of(
            "pass", "● 통과", "fail", "✕ 실패", "error", "⚠ 오류", "skipped", "– 건너뜀");

    public static String html(Map<String, Object> run, Map<String, String> compare) {
        return html(run, compare, Masker.none());
    }

    /** masker: 본문을 보기 좋게 풀면(JSON 이스케이프 해제) 가려지지 않은 비밀값이 드러날 수 있으므로 HTML 이스케이프 전에 가립니다. */
    @SuppressWarnings("unchecked")
    public static String html(Map<String, Object> run, Map<String, String> compare, Masker masker) {
        run = (Map<String, Object>) masker.maskDeep(run);
        StringBuilder sb = new StringBuilder();
        Map<?, ?> counts = (Map<?, ?>) run.get("counts");
        List<?> results = (List<?>) run.get("results");
        String title = "http-deck 리포트 — " + run.get("startedAt");
        sb.append("<!DOCTYPE html><html lang=\"ko\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<title>").append(esc(title)).append("</title><style>").append(CSS).append("</style></head><body>");
        sb.append("<h1>http-deck 실행 리포트</h1>");
        sb.append("<table class=\"meta\">");
        row(sb, "실행 id", run.get("id"));
        row(sb, "환경", run.get("env") == null ? "환경 없음" : run.get("env"));
        row(sb, "범위", run.get("scope"));
        row(sb, "시작 시각", run.get("startedAt"));
        row(sb, "걸린 시간", String.format("%.1f초", ((Number) run.get("durationMs")).longValue() / 1000.0));
        row(sb, "상태", "done".equals(run.get("status")) ? "완료" : "stopped".equals(run.get("status")) ? "중지됨" : "실행 중");
        sb.append("</table>");
        sb.append("<p class=\"summary\">")
                .append("<span class=\"st pass\">통과 ").append(counts.get("pass")).append("</span> · ")
                .append("<span class=\"st fail\">실패 ").append(counts.get("fail")).append("</span> · ")
                .append("<span class=\"st error\">오류 ").append(counts.get("error")).append("</span> · ")
                .append("<span class=\"st skipped\">건너뜀 ").append(counts.get("skipped")).append("</span></p>");

        sb.append("<h2>실패 목록</h2>");
        boolean anyFail = false;
        sb.append("<ul class=\"fails\">");
        for (Object o : results) {
            Map<?, ?> r = (Map<?, ?>) o;
            String st = String.valueOf(r.get("status"));
            if (!st.equals("fail") && !st.equals("error")) continue;
            anyFail = true;
            sb.append("<li><a href=\"#r").append(r.get("index")).append("\">").append(badge(st)).append(' ')
                    .append(esc(r.get("name"))).append("</a> <span class=\"muted\">").append(esc(r.get("file"))).append(':').append(r.get("line")).append("</span>");
            String mark = compare.get(String.valueOf(r.get("requestId")));
            if (mark != null) sb.append(' ').append(markLabel(mark));
            if (r.get("error") != null) sb.append(" — ").append(esc(r.get("error")));
            sb.append("</li>");
        }
        sb.append("</ul>");
        if (!anyFail) sb.append("<p>실패한 요청이 없습니다.</p>");

        sb.append("<h2>요청별 상세</h2>");
        for (Object o : results) {
            Map<?, ?> r = (Map<?, ?>) o;
            String st = String.valueOf(r.get("status"));
            sb.append("<section class=\"req\" id=\"r").append(r.get("index")).append("\">");
            sb.append("<h3>").append(badge(st)).append(' ').append(esc(r.get("name")));
            String mark = compare.get(String.valueOf(r.get("requestId")));
            if (mark != null) sb.append(' ').append(markLabel(mark));
            sb.append("</h3>");
            sb.append("<p class=\"muted\">").append(esc(r.get("file"))).append(':').append(r.get("line")).append("</p>");
            Map<?, ?> req = (Map<?, ?>) r.get("request");
            if (req != null) {
                sb.append("<pre>").append(esc(req.get("method"))).append(' ').append(esc(req.get("url")));
                for (Object h : (List<?>) req.get("headers")) {
                    Map<?, ?> hm = (Map<?, ?>) h;
                    sb.append('\n').append(esc(hm.get("name"))).append(": ").append(esc(hm.get("value")));
                }
                if (req.get("body") != null && !String.valueOf(req.get("body")).isEmpty()) sb.append("\n\n").append(esc(req.get("body")));
                sb.append("</pre>");
            }
            if (r.get("error") != null) sb.append("<p class=\"err\">").append(esc(r.get("error"))).append("</p>");
            Map<?, ?> resp = (Map<?, ?>) r.get("response");
            if (resp != null) {
                sb.append("<p>응답 코드 <b>").append(resp.get("status")).append("</b> · ").append(r.get("timeMs")).append(" ms</p>");
            }
            List<?> as = (List<?>) r.get("assertions");
            if (as != null && !as.isEmpty()) {
                sb.append("<table class=\"asr\"><tr><th>결과</th><th>검증</th><th>기대값</th><th>실제값</th></tr>");
                for (Object a : as) {
                    Map<?, ?> am = (Map<?, ?>) a;
                    boolean pass = Boolean.TRUE.equals(am.get("pass"));
                    sb.append("<tr class=\"").append(pass ? "ok" : "bad").append("\"><td>").append(pass ? "● 통과" : "✕ 실패")
                            .append("</td><td><code>").append(esc(am.get("expr"))).append("</code></td><td><code>")
                            .append(esc(am.get("expected"))).append("</code></td><td><code>").append(esc(am.get("actual"))).append("</code></td></tr>");
                }
                sb.append("</table>");
            }
            List<?> ws = (List<?>) r.get("warnings");
            if (ws != null) for (Object w : ws) sb.append("<p class=\"warn\">⚠ ").append(esc(w)).append("</p>");
            if (resp != null) {
                sb.append("<details><summary>응답 헤더·본문</summary><pre>");
                for (Object h : (List<?>) resp.get("headers")) {
                    Map<?, ?> hm = (Map<?, ?>) h;
                    sb.append(esc(hm.get("name"))).append(": ").append(esc(hm.get("value"))).append('\n');
                }
                sb.append('\n').append(esc(masker.mask(prettyBody(String.valueOf(resp.get("body"))))));
                if (Boolean.TRUE.equals(resp.get("truncated"))) sb.append("\n… (256 KB 넘어서 잘림)");
                sb.append("</pre></details>");
            }
            String note = r.get("note") == null ? "" : String.valueOf(r.get("note"));
            sb.append("<div class=\"note\"><b>QA 메모</b><p>").append(note.isBlank() ? "<span class=\"muted\">(없음)</span>" : esc(note)).append("</p></div>");
            sb.append("</section>");
        }
        sb.append("</body></html>");
        return sb.toString();
    }

    static String prettyBody(String body) {
        String t = body.trim();
        if (t.startsWith("{") || t.startsWith("[")) {
            try {
                return Json.pretty(Json.parse(t));
            } catch (Json.JsonException ignored) {
                // 원문
            }
        }
        return body;
    }

    private static String markLabel(String mark) {
        return mark.equals("new-fail") ? "<span class=\"mark newfail\">▼ 새 실패</span>" : "<span class=\"mark recovered\">▲ 복구</span>";
    }

    private static String badge(String st) {
        return "<span class=\"st " + st + "\">" + LABEL.getOrDefault(st, st) + "</span>";
    }

    private static void row(StringBuilder sb, String k, Object v) {
        sb.append("<tr><th>").append(esc(k)).append("</th><td>").append(esc(v)).append("</td></tr>");
    }

    public static String esc(Object o) {
        if (o == null) return "";
        String s = String.valueOf(o);
        StringBuilder sb = new StringBuilder(s.length());
        for (char c : s.toCharArray()) {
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
            :root{color-scheme:light dark;--fg:#1d1f23;--bg:#fff;--muted:#666;--line:#ddd;--pass:#1a7f37;--fail:#c62828;--error:#b25e00;--skip:#666}
            @media (prefers-color-scheme:dark){:root{--fg:#e6e6e6;--bg:#16181c;--muted:#9aa;--line:#333;--pass:#4cc26b;--fail:#ff6b6b;--error:#f0a040;--skip:#999}}
            body{font:14px/1.5 -apple-system,system-ui,sans-serif;color:var(--fg);background:var(--bg);max-width:1000px;margin:24px auto;padding:0 16px}
            pre{background:rgba(127,127,127,.12);padding:8px;overflow:auto;white-space:pre-wrap;word-break:break-all}
            table{border-collapse:collapse;margin:8px 0}th,td{border:1px solid var(--line);padding:4px 8px;text-align:left;vertical-align:top}
            .muted{color:var(--muted)}.st{font-weight:600}.st.pass{color:var(--pass)}.st.fail{color:var(--fail)}.st.error{color:var(--error)}.st.skipped{color:var(--skip)}
            .bad td:first-child{color:var(--fail);font-weight:600}.ok td:first-child{color:var(--pass)}
            .req{border-top:1px solid var(--line);padding-top:8px;margin-top:16px}.err{color:var(--error)}.warn{color:var(--error)}
            .mark{font-size:12px;border:1px solid currentColor;border-radius:4px;padding:0 4px}.newfail{color:var(--fail)}.recovered{color:var(--pass)}
            .note{border-left:3px solid var(--line);padding-left:8px}
            """;
}
