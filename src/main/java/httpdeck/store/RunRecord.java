package httpdeck.store;

import httpdeck.json.Json;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One run. Results are JSON-shaped maps; everything stored in them is already masked.
 * Methods are synchronized because the runner thread writes while HTTP handlers read.
 */
public final class RunRecord {
    public static final String RUNNING = "running";
    public static final String DONE = "done";
    public static final String STOPPED = "stopped";

    public String id;
    public String env;
    public String scope;
    public long startedAt;
    public long durationMs;
    public String state = RUNNING;
    public String rerunOf;
    public String fileName;
    public int current = -1;
    public final List<Map<String, Object>> results = new ArrayList<>();

    private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    public static RunRecord create(String env, String scope) {
        RunRecord r = new RunRecord();
        r.id = Long.toHexString(ThreadLocalRandom.current().nextLong(0x100000L, 0xFFFFFFL));
        r.env = env == null ? "" : env;
        r.scope = scope;
        r.startedAt = System.currentTimeMillis();
        r.fileName = FILE_TS.format(Instant.ofEpochMilli(r.startedAt).atZone(ZoneId.systemDefault())) + "-" + r.id + ".json";
        return r;
    }

    public synchronized Map<String, Object> result(int index) {
        return index >= 0 && index < results.size() ? results.get(index) : null;
    }

    public synchronized Map<String, Integer> counts() {
        Map<String, Integer> c = new LinkedHashMap<>();
        c.put("pass", 0);
        c.put("fail", 0);
        c.put("error", 0);
        c.put("skipped", 0);
        for (Map<String, Object> r : results) {
            String s = (String) r.get("status");
            if (c.containsKey(s)) {
                c.put(s, c.get(s) + 1);
            }
        }
        return c;
    }

    public synchronized int doneCount() {
        int n = 0;
        for (Map<String, Object> r : results) {
            String s = (String) r.get("status");
            if (!"pending".equals(s) && !"running".equals(s)) {
                n++;
            }
        }
        return n;
    }

    public synchronized boolean hasFailures() {
        Map<String, Integer> c = counts();
        return c.get("fail") > 0 || c.get("error") > 0;
    }

    public synchronized Map<String, Object> summaryJson() {
        return Json.obj("id", id, "env", env, "scope", scope, "startedAt", startedAt,
                "startedAtText", startedText(), "durationMs", durationMs, "state", state,
                "rerunOf", rerunOf, "file", fileName, "total", results.size(), "counts", new LinkedHashMap<>(counts()));
    }

    public synchronized Map<String, Object> toJson() {
        Map<String, Object> m = summaryJson();
        List<Object> copy = new ArrayList<>();
        for (Map<String, Object> r : results) {
            copy.add(new LinkedHashMap<>(r));
        }
        m.put("results", copy);
        return m;
    }

    public String startedText() {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .format(Instant.ofEpochMilli(startedAt).atZone(ZoneId.systemDefault()));
    }

    public static RunRecord fromJson(Map<String, Object> m, String fileName) {
        RunRecord r = new RunRecord();
        r.id = Json.str(m, "id");
        r.env = Json.str(m, "env");
        r.scope = Json.str(m, "scope");
        r.startedAt = Json.num(m, "startedAt", 0);
        r.durationMs = Json.num(m, "durationMs", 0);
        r.state = Json.str(m, "state");
        if (RUNNING.equals(r.state)) {
            // A run that was in progress when the server stopped never finishes.
            r.state = STOPPED;
        }
        r.rerunOf = Json.str(m, "rerunOf");
        r.fileName = fileName;
        List<Object> rs = Json.asList(m.get("results"));
        if (rs != null) {
            for (Object o : rs) {
                Map<String, Object> res = Json.asMap(o);
                if (res != null) {
                    r.results.add(new LinkedHashMap<>(res));
                }
            }
        }
        return r;
    }
}
