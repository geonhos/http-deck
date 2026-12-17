package httpdeck.store;

import httpdeck.json.Json;
import httpdeck.run.RunState;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** <dir>/.httpdeck/runs/<시작시각>-<id>.json 으로 실행 기록을 저장합니다. */
public final class RunStore {
    private final Path runsDir;
    private final Map<String, Path> files = new ConcurrentHashMap<>();

    public RunStore(Path root) {
        this.runsDir = root.resolve(".httpdeck").resolve("runs");
    }

    public Path dir() { return runsDir; }

    public synchronized Path save(String fileName, Map<String, Object> run) {
        try {
            Files.createDirectories(runsDir);
            Path target = runsDir.resolve(fileName);
            Path tmp = runsDir.resolve(fileName + ".tmp");
            Files.writeString(tmp, Json.pretty(run));
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            files.put(String.valueOf(run.get("id")), target);
            return target;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path save(RunState state) {
        return save(state.fileName(), state.toJson());
    }

    private List<Path> filesNewestFirst() {
        if (!Files.isDirectory(runsDir)) return List.of();
        try (Stream<Path> s = Files.list(runsDir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private Path find(String id) {
        Path p = files.get(id);
        if (p != null && Files.isRegularFile(p)) return p;
        if (!id.matches("[A-Za-z0-9]+")) return null;
        for (Path f : filesNewestFirst()) {
            if (f.getFileName().toString().endsWith("-" + id + ".json")) {
                files.put(id, f);
                return f;
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    public synchronized Map<String, Object> load(String id) {
        Path p = find(id);
        if (p == null) return null;
        try {
            return (Map<String, Object>) Json.parse(Files.readString(p));
        } catch (IOException | Json.JsonException e) {
            return null;
        }
    }

    /** 모든 실행 기록(전체 내용), 최신 순. 읽을 수 없는 파일은 건너뜁니다. */
    @SuppressWarnings("unchecked")
    public synchronized List<Map<String, Object>> all() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Path f : filesNewestFirst()) {
            try {
                Object o = Json.parse(Files.readString(f));
                if (o instanceof Map<?, ?> m && m.get("id") != null) {
                    out.add((Map<String, Object>) m);
                    files.put(String.valueOf(m.get("id")), f);
                }
            } catch (IOException | Json.JsonException ignored) {
                // 깨진 파일은 목록에서 뺍니다.
            }
        }
        out.sort(Comparator.comparing((Map<String, Object> m) -> time(m)).reversed());
        return out;
    }

    static java.time.OffsetDateTime time(Map<String, Object> run) {
        try {
            return java.time.OffsetDateTime.parse(String.valueOf(run.get("startedAt")));
        } catch (RuntimeException e) {
            return java.time.OffsetDateTime.MIN;
        }
    }

    /** 목록용 요약(결과 본문 없이). */
    public static Map<String, Object> summary(Map<String, Object> run) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String k : List.of("id", "env", "scope", "rerunOf", "startedAt", "durationMs", "status", "total", "completed", "counts")) {
            if (run.containsKey(k)) m.put(k, run.get(k));
        }
        return m;
    }

    @SuppressWarnings("unchecked")
    public synchronized boolean saveNote(String id, int index, String note) {
        Path p = find(id);
        if (p == null) return false;
        Map<String, Object> run = load(id);
        if (run == null) return false;
        List<Object> results = (List<Object>) run.get("results");
        if (index < 0 || index >= results.size()) return false;
        ((Map<String, Object>) results.get(index)).put("note", note);
        save(p.getFileName().toString(), run);
        return true;
    }

    /**
     * 직전 실행과 비교: 같은 환경에서 이 실행보다 먼저 시작했고 그 요청을 포함한 가장 최근 실행의 상태와 비교합니다.
     * 결과: requestId → "new-fail" | "recovered".
     */
    public static Map<String, String> compare(Map<String, Object> run, List<Map<String, Object>> newestFirst) {
        Map<String, String> marks = new LinkedHashMap<>();
        String env = String.valueOf(run.get("env"));
        java.time.OffsetDateTime started = time(run);
        Map<String, String> prev = new LinkedHashMap<>();
        for (Map<String, Object> other : newestFirst) {
            if (other.get("id").equals(run.get("id"))) continue;
            if (!env.equals(String.valueOf(other.get("env")))) continue;
            if (!time(other).isBefore(started)) continue;
            for (Object o : (List<?>) other.get("results")) {
                Map<?, ?> r = (Map<?, ?>) o;
                String st = String.valueOf(r.get("status"));
                if (st.equals("skipped")) continue;
                prev.putIfAbsent(String.valueOf(r.get("requestId")), st);
            }
        }
        for (Object o : (List<?>) run.get("results")) {
            Map<?, ?> r = (Map<?, ?>) o;
            String id = String.valueOf(r.get("requestId"));
            String now = String.valueOf(r.get("status"));
            String before = prev.get(id);
            if (before == null) continue;
            boolean nowBad = now.equals("fail") || now.equals("error");
            boolean beforeBad = before.equals("fail") || before.equals("error");
            if (nowBad && before.equals("pass")) marks.put(id, "new-fail");
            else if (now.equals("pass") && beforeBad) marks.put(id, "recovered");
        }
        return marks;
    }

    /** 환경별 요청의 마지막 결과: requestId → {status, runId, index}. 건너뜀은 무시합니다. */
    public static Map<String, Object> lastResults(String env, List<Map<String, Object>> newestFirst) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map<String, Object> run : newestFirst) {
            if (env != null && !env.equals(String.valueOf(run.get("env")))) continue;
            for (Object o : (List<?>) run.get("results")) {
                Map<?, ?> r = (Map<?, ?>) o;
                if ("skipped".equals(r.get("status"))) continue;
                String id = String.valueOf(r.get("requestId"));
                if (out.containsKey(id)) continue;
                Map<String, Object> v = new LinkedHashMap<>();
                v.put("status", r.get("status"));
                v.put("runId", run.get("id"));
                v.put("index", r.get("index"));
                out.put(id, v);
            }
        }
        return out;
    }
}
