package httpdeck.run;

import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 실행 하나의 진행 상태와 결과. 결과 Map 은 이미 비밀값이 가려진 상태로 들어옵니다. */
public final class RunState {
    public final String id;
    public final String env;
    public final String scope;
    public final List<String> ids;
    public final OffsetDateTime startedAt;
    final List<Map<String, Object>> results = new ArrayList<>();
    volatile String status = "running";
    volatile String current;
    volatile boolean stopRequested;
    volatile long durationMs;
    public String rerunOf;
    /** 지금 보내고 있는 요청. 중지하면 취소해서 시간 초과까지 기다리지 않게 합니다. */
    volatile java.util.concurrent.Future<?> inFlight;

    public RunState(String env, String scope, List<String> ids) {
        this.id = UUID.randomUUID().toString().replace("-", "").substring(0, 8);
        this.env = env;
        this.scope = scope;
        this.ids = List.copyOf(ids);
        this.startedAt = OffsetDateTime.now().truncatedTo(ChronoUnit.MILLIS);
    }

    public void stop() {
        stopRequested = true;
        java.util.concurrent.Future<?> f = inFlight;
        if (f != null) f.cancel(true);
    }

    public boolean running() { return status.equals("running"); }

    public String fileName() {
        return startedAt.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + "-" + id + ".json";
    }

    public synchronized void setNote(int index, String note) {
        if (index < 0 || index >= results.size()) throw new IndexOutOfBoundsException("결과 번호가 없습니다: " + index);
        results.get(index).put("note", note);
    }

    synchronized void add(Map<String, Object> r) { results.add(r); }

    public synchronized Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("env", env);
        m.put("scope", scope);
        if (rerunOf != null) m.put("rerunOf", rerunOf);
        m.put("startedAt", startedAt.toString());
        m.put("durationMs", durationMs);
        m.put("status", status);
        m.put("total", ids.size());
        m.put("completed", results.size());
        m.put("current", current);
        m.put("counts", counts(results));
        List<Object> copy = new ArrayList<>();
        for (Map<String, Object> r : results) copy.add(new LinkedHashMap<>(r));
        m.put("results", copy);
        return m;
    }

    public static Map<String, Object> counts(List<?> results) {
        Map<String, Object> c = new LinkedHashMap<>();
        long pass = 0, fail = 0, error = 0, skipped = 0;
        for (Object o : results) {
            String s = String.valueOf(((Map<?, ?>) o).get("status"));
            switch (s) {
                case "pass" -> pass++;
                case "fail" -> fail++;
                case "error" -> error++;
                default -> skipped++;
            }
        }
        c.put("pass", pass);
        c.put("fail", fail);
        c.put("error", error);
        c.put("skipped", skipped);
        return c;
    }
}
