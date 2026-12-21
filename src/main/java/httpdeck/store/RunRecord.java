package httpdeck.store;

import httpdeck.assertion.AssertionResult;
import httpdeck.json.Json;
import httpdeck.parse.Header;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A run and its results. Synchronize on the record when reading or changing it from several threads. */
public final class RunRecord {
    public static final String RUNNING = "running";
    public static final String DONE = "done";
    public static final String STOPPED = "stopped";
    public static final List<String> STATUSES = List.of("pass", "fail", "error", "skipped");

    public String id;
    public String env;
    public String scope;
    /** Name of the run profile, or null if the run used none. */
    public String profile;
    /** Names of the {@code --var} values the run used; the values are not stored, they may be secrets. */
    public List<String> overrideNames = List.of();
    public Instant startedAt;
    public long durationMs;
    public String state = RUNNING;
    public String current;
    public final List<ResultEntry> results = new ArrayList<>();

    public synchronized Map<String, Long> counts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        STATUSES.forEach(s -> counts.put(s, 0L));
        for (ResultEntry r : results) {
            counts.computeIfPresent(r.status, (k, v) -> v + 1);
        }
        return counts;
    }

    public synchronized long done() {
        return results.stream().filter(r -> !ResultEntry.PENDING.equals(r.status)).count();
    }

    public synchronized Map<String, Object> toJson() {
        List<Object> list = new ArrayList<>();
        for (ResultEntry r : results) {
            list.add(resultJson(r));
        }
        Map<String, Object> json = Json.obj(
                "id", id,
                "env", env,
                "scope", scope,
                "startedAt", startedAt.toString(),
                "durationMs", durationMs,
                "state", state,
                "progress", Json.obj("done", done(), "total", (long) results.size(), "current", current),
                "counts", counts(),
                "results", list);
        if (profile != null) {
            json.put("profile", profile);
        }
        if (!overrideNames.isEmpty()) {
            json.put("overrideNames", new ArrayList<>(overrideNames));
        }
        return json;
    }

    private static Map<String, Object> resultJson(ResultEntry r) {
        List<Object> assertions = new ArrayList<>();
        for (AssertionResult a : r.assertions) {
            assertions.add(Json.obj("text", a.text(), "implicit", a.implicit(), "passed", a.passed(),
                    "expected", a.expected(), "actual", a.actual()));
        }
        Object request = r.request == null ? null : Json.obj("method", r.request.method(), "url", r.request.url(),
                "headers", headersJson(r.request.headers()), "body", r.request.body());
        Object response = r.response == null ? null : Json.obj("status", (long) r.response.status(),
                "headers", headersJson(r.response.headers()), "body", r.response.body(), "truncated", r.response.truncated());
        return Json.obj(
                "index", (long) r.index,
                "requestId", r.requestId,
                "name", r.name,
                "file", r.file,
                "line", (long) r.line,
                "status", r.status,
                "request", request,
                "response", response,
                "timeMs", r.timeMs,
                "assertions", assertions,
                "error", r.error,
                "warnings", new ArrayList<>(r.warnings),
                "note", r.note);
    }

    public static List<Object> headersJson(List<Header> headers) {
        List<Object> list = new ArrayList<>();
        for (Header h : headers) {
            list.add(Json.obj("name", h.name(), "value", h.value()));
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    public static RunRecord fromJson(Map<String, Object> m) {
        RunRecord rec = new RunRecord();
        rec.id = (String) m.get("id");
        rec.env = (String) m.get("env");
        rec.scope = (String) m.get("scope");
        rec.profile = (String) m.get("profile");
        if (m.get("overrideNames") instanceof List<?> names) {
            rec.overrideNames = names.stream().map(String::valueOf).toList();
        }
        rec.startedAt = Instant.parse((String) m.get("startedAt"));
        rec.durationMs = num(m.get("durationMs"));
        rec.state = (String) m.get("state");
        for (Object o : (List<Object>) m.get("results")) {
            Map<String, Object> j = (Map<String, Object>) o;
            ResultEntry r = new ResultEntry();
            r.index = (int) num(j.get("index"));
            r.requestId = (String) j.get("requestId");
            r.name = (String) j.get("name");
            r.file = (String) j.get("file");
            r.line = (int) num(j.get("line"));
            r.status = (String) j.get("status");
            if (j.get("request") instanceof Map<?, ?> req) {
                Map<String, Object> q = (Map<String, Object>) req;
                r.request = new SentRequest((String) q.get("method"), (String) q.get("url"),
                        headers(q.get("headers")), (String) q.get("body"));
            }
            if (j.get("response") instanceof Map<?, ?> res) {
                Map<String, Object> s = (Map<String, Object>) res;
                r.response = new ReceivedResponse((int) num(s.get("status")), headers(s.get("headers")),
                        (String) s.get("body"), Boolean.TRUE.equals(s.get("truncated")));
            }
            r.timeMs = j.get("timeMs") == null ? null : num(j.get("timeMs"));
            for (Object a : (List<Object>) j.get("assertions")) {
                Map<String, Object> am = (Map<String, Object>) a;
                r.assertions.add(new AssertionResult((String) am.get("text"), Boolean.TRUE.equals(am.get("implicit")),
                        Boolean.TRUE.equals(am.get("passed")), (String) am.get("expected"), (String) am.get("actual")));
            }
            r.error = (String) j.get("error");
            for (Object w : (List<Object>) j.get("warnings")) {
                r.warnings.add((String) w);
            }
            r.note = j.get("note") == null ? "" : (String) j.get("note");
            rec.results.add(r);
        }
        return rec;
    }

    @SuppressWarnings("unchecked")
    private static List<Header> headers(Object o) {
        List<Header> list = new ArrayList<>();
        if (o instanceof List<?> l) {
            for (Object h : l) {
                Map<String, Object> hm = (Map<String, Object>) h;
                list.add(new Header((String) hm.get("name"), (String) hm.get("value")));
            }
        }
        return list;
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
