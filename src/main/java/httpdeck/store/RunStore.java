package httpdeck.store;

import httpdeck.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Run records under {@code <root>/.httpdeck/runs/<runId>.json}, with an in-memory summary index. */
public final class RunStore {
    private static final Pattern RUN_ID = Pattern.compile("\\d{8}-\\d{6}-[0-9a-f]{6}");
    private static final String INTERRUPTED = "http-deck이 실행 도중 종료되어 실행하지 않았습니다.";
    private static final DateTimeFormatter ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** What the index keeps about a run. */
    public record Summary(String id, String env, String scope, Instant startedAt, long durationMs, String state,
                          Map<String, Long> counts, Map<String, String> statusById, Map<String, Integer> indexById) {
        public Map<String, Object> toJson() {
            return Json.obj("id", id, "env", env, "scope", scope, "startedAt", startedAt.toString(),
                    "durationMs", durationMs, "state", state, "counts", counts);
        }

        boolean finished() {
            return RunRecord.DONE.equals(state) || RunRecord.STOPPED.equals(state);
        }
    }

    private final Path dir;
    private final Map<String, Summary> index = new ConcurrentHashMap<>();

    public RunStore(Path root) {
        this.dir = root.resolve(".httpdeck").resolve("runs");
        if (Files.isDirectory(dir)) {
            try (Stream<Path> files = Files.list(dir)) {
                files.filter(p -> p.getFileName().toString().endsWith(".json")).forEach(p -> {
                    try {
                        String name = p.getFileName().toString();
                        RunRecord rec = readFile(p);
                        if (!name.equals(rec.id + ".json") || !RUN_ID.matcher(rec.id).matches()) {
                            System.err.println("실행 기록의 id가 파일 이름과 맞지 않아 건너뜁니다: " + p);
                            return;
                        }
                        index(rec);
                    } catch (RuntimeException | IOException e) {
                        System.err.println("실행 기록을 읽지 못했습니다: " + p + " (" + e.getMessage() + ")");
                    }
                });
            } catch (IOException e) {
                System.err.println("실행 기록 폴더를 읽지 못했습니다: " + dir + " (" + e.getMessage() + ")");
            }
        }
    }

    public static String newRunId(Instant at) {
        return ID_TIME.format(at.atZone(ZoneId.systemDefault()))
                + "-" + String.format("%06x", ThreadLocalRandom.current().nextInt(0x1000000));
    }

    public Path fileOf(String id) {
        return dir.resolve(id + ".json");
    }

    public synchronized Path save(RunRecord rec) throws IOException {
        // The id becomes a file name: it must be a run id, and the file must stay inside the runs folder.
        if (rec.id == null || !RUN_ID.matcher(rec.id).matches()
                || !dir.toAbsolutePath().normalize().equals(fileOf(rec.id).toAbsolutePath().normalize().getParent())) {
            throw new IOException("실행 기록 id가 잘못되었습니다: " + rec.id);
        }
        Files.createDirectories(dir);
        String json;
        synchronized (rec) {
            json = Json.pretty(rec.toJson());
            index(rec);
        }
        Path file = fileOf(rec.id);
        Path tmp = dir.resolve(rec.id + ".json.tmp");
        Files.writeString(tmp, json, StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return file;
    }

    /** Loads a stored run, or null if the id is unknown or malformed. */
    public RunRecord load(String id) throws IOException {
        if (id == null || !RUN_ID.matcher(id).matches() || !Files.isRegularFile(fileOf(id))) {
            return null;
        }
        RunRecord rec = readFile(fileOf(id));
        return id.equals(rec.id) ? rec : null;
    }

    /**
     * Reads a stored run. A run in progress in this process is served from memory, never read back from disk, so a
     * stored "running" run was left by a process that ended mid-run: it reads as stopped, its pending requests as
     * skipped.
     */
    @SuppressWarnings("unchecked")
    private static RunRecord readFile(Path p) throws IOException {
        RunRecord rec = RunRecord.fromJson((Map<String, Object>) Json.parse(Files.readString(p, StandardCharsets.UTF_8)));
        if (RunRecord.RUNNING.equals(rec.state)) {
            rec.state = RunRecord.STOPPED;
            for (ResultEntry r : rec.results) {
                if (ResultEntry.PENDING.equals(r.status)) {
                    r.status = "skipped";
                    r.error = INTERRUPTED;
                }
            }
        }
        return rec;
    }

    private void index(RunRecord rec) {
        Map<String, String> statusById = new HashMap<>();
        Map<String, Integer> indexById = new HashMap<>();
        for (ResultEntry r : rec.results) {
            statusById.put(r.requestId, r.status);
            indexById.put(r.requestId, r.index);
        }
        index.put(rec.id, new Summary(rec.id, rec.env, rec.scope, rec.startedAt, rec.durationMs, rec.state,
                rec.counts(), statusById, indexById));
    }

    /** All runs, newest first. */
    public List<Summary> list() {
        List<Summary> list = new ArrayList<>(index.values());
        list.sort(Comparator.comparing(Summary::startedAt).reversed());
        return list;
    }

    public Summary summary(String id) {
        return index.get(id);
    }

    /** The latest finished run with the same env that started before the given run, or null. */
    public Summary previousOf(RunRecord rec) {
        return list().stream()
                .filter(s -> !s.id().equals(rec.id) && s.finished() && Objects.equals(s.env(), rec.env)
                        && s.startedAt().isBefore(rec.startedAt))
                .findFirst().orElse(null);
    }

    /** Per request id: status of the most recent run containing it (pending entries ignored). */
    public Map<String, Map<String, Object>> lastResults() {
        Map<String, Map<String, Object>> last = new LinkedHashMap<>();
        for (Summary s : list()) {
            s.statusById().forEach((reqId, status) -> {
                if (!ResultEntry.PENDING.equals(status) && !last.containsKey(reqId)) {
                    last.put(reqId, Json.obj("status", status, "runId", s.id(), "index", (long) s.indexById().get(reqId)));
                }
            });
        }
        return last;
    }

    /** {@code {"previousRunId", "byRequest": {id: "newFail" | "recovered"}}}. */
    public Map<String, Object> comparison(RunRecord rec) {
        Summary prev = previousOf(rec);
        Map<String, Object> byRequest = new LinkedHashMap<>();
        if (prev != null) {
            synchronized (rec) {
                for (ResultEntry r : rec.results) {
                    String before = prev.statusById().get(r.requestId);
                    if (before == null) {
                        continue;
                    }
                    boolean nowBad = r.status.equals("fail") || r.status.equals("error");
                    boolean wasBad = before.equals("fail") || before.equals("error");
                    if (before.equals("pass") && nowBad) {
                        byRequest.put(r.requestId, "newFail");
                    } else if (wasBad && r.status.equals("pass")) {
                        byRequest.put(r.requestId, "recovered");
                    }
                }
            }
        }
        return Json.obj("previousRunId", prev == null ? null : prev.id(), "byRequest", byRequest);
    }
}
