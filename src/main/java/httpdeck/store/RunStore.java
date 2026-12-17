package httpdeck.store;

import httpdeck.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/** Stores runs as {@code <root>/.httpdeck/runs/<start time>-<id>.json}. */
public final class RunStore {
    public final Path dir;
    private final Map<String, RunRecord> cache = new ConcurrentHashMap<>();

    public RunStore(Path root) {
        this.dir = root.resolve(".httpdeck").resolve("runs");
    }

    public synchronized void save(RunRecord run) {
        cache.put(run.id, run);
        try {
            Files.createDirectories(dir);
            Path target = dir.resolve(run.fileName);
            Path tmp = dir.resolve(run.fileName + ".tmp");
            Files.writeString(tmp, Json.pretty(run.toJson()), StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            System.err.println("실행 기록을 저장하지 못했습니다: " + e.getMessage());
        }
    }

    public Path fileOf(RunRecord run) {
        return dir.resolve(run.fileName);
    }

    /** All runs, newest first. */
    public synchronized List<RunRecord> list() {
        loadAll();
        List<RunRecord> out = new ArrayList<>(cache.values());
        out.sort(Comparator.comparingLong((RunRecord r) -> r.startedAt).reversed());
        return out;
    }

    public synchronized RunRecord get(String id) {
        RunRecord r = cache.get(id);
        if (r == null) {
            loadAll();
            r = cache.get(id);
        }
        return r;
    }

    private void loadAll() {
        if (!Files.isDirectory(dir)) {
            return;
        }
        Set<String> known = ConcurrentHashMap.newKeySet();
        for (RunRecord r : cache.values()) {
            known.add(r.fileName);
        }
        try (Stream<Path> s = Files.list(dir)) {
            s.filter(p -> p.getFileName().toString().endsWith(".json"))
                    .filter(p -> !known.contains(p.getFileName().toString()))
                    .forEach(p -> {
                        try {
                            Map<String, Object> m = Json.asMap(Json.parse(Files.readString(p, StandardCharsets.UTF_8)));
                            if (m != null && m.get("id") != null) {
                                RunRecord r = RunRecord.fromJson(m, p.getFileName().toString());
                                cache.putIfAbsent(r.id, r);
                            }
                        } catch (IOException | RuntimeException e) {
                            System.err.println("실행 기록을 읽지 못했습니다: " + p.getFileName() + ": " + e.getMessage());
                        }
                    });
        } catch (IOException e) {
            System.err.println("실행 기록 폴더를 읽지 못했습니다: " + e.getMessage());
        }
    }

    /**
     * Compares a run with earlier runs in the same environment. For each request the baseline is the most recent
     * earlier run (same env) where that request finished with pass, fail or error.
     * Returns request id → "new-fail" or "recovered".
     */
    public synchronized Map<String, String> compare(RunRecord run) {
        Map<String, String> out = new LinkedHashMap<>();
        List<RunRecord> earlier = new ArrayList<>();
        for (RunRecord r : list()) {
            if (r != run && r.startedAt < run.startedAt && eq(r.env, run.env) && !RunRecord.RUNNING.equals(r.state)) {
                earlier.add(r); // newest first
            }
        }
        List<Map<String, Object>> results;
        synchronized (run) {
            results = new ArrayList<>(run.results);
        }
        for (Map<String, Object> res : results) {
            String id = (String) res.get("id");
            String now = (String) res.get("status");
            String before = previousStatus(earlier, id);
            if (before == null || now == null) {
                continue;
            }
            boolean nowBad = now.equals("fail") || now.equals("error");
            boolean beforeBad = before.equals("fail") || before.equals("error");
            if (nowBad && before.equals("pass")) {
                out.put(id, "new-fail");
            } else if (now.equals("pass") && beforeBad) {
                out.put(id, "recovered");
            }
        }
        return out;
    }

    private static String previousStatus(List<RunRecord> earlier, String id) {
        for (RunRecord r : earlier) {
            synchronized (r) {
                for (Map<String, Object> res : r.results) {
                    if (id.equals(res.get("id"))) {
                        String s = (String) res.get("status");
                        if ("pass".equals(s) || "fail".equals(s) || "error".equals(s)) {
                            return s;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean eq(String a, String b) {
        return (a == null ? "" : a).equals(b == null ? "" : b);
    }
}
