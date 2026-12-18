package httpdeck.run;

import httpdeck.group.Workspace;
import httpdeck.parse.RequestSpec;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Starts runs one at a time on a single worker thread and tracks stop flags. */
public final class RunManager {
    private final Supplier<Workspace> workspace;
    private final RunStore store;
    private final Duration timeout;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "httpdeck-runner");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, AtomicBoolean> stops = new ConcurrentHashMap<>();

    public RunManager(Supplier<Workspace> workspace, RunStore store, Duration timeout) {
        this.workspace = workspace;
        this.store = store;
        this.timeout = timeout;
    }

    public RunStore store() {
        return store;
    }

    /** Starts a run in the background and returns its record immediately. */
    public RunRecord start(String env, String scope, List<RequestSpec> specs, String rerunOf) {
        Workspace ws = workspace.get();
        RunRecord run = Runner.prepare(env, scope, specs, ws.masker);
        run.rerunOf = rerunOf;
        store.save(run);
        AtomicBoolean stop = new AtomicBoolean(false);
        stops.put(run.id, stop);
        List<RequestSpec> copy = new ArrayList<>(specs);
        worker.submit(() -> {
            try {
                new Runner(ws, timeout, store).execute(run, copy, stop);
            } catch (RuntimeException | StackOverflowError e) {
                System.err.println("실행 중 오류: " + e);
                synchronized (run) {
                    run.state = RunRecord.STOPPED;
                }
                store.save(run);
            } finally {
                stops.remove(run.id);
            }
        });
        return run;
    }

    /** Runs synchronously (for the {@code run} command). */
    public RunRecord runNow(String env, String scope, List<RequestSpec> specs) throws Exception {
        Workspace ws = workspace.get();
        RunRecord run = Runner.prepare(env, scope, specs, ws.masker);
        store.save(run);
        Future<?> f = worker.submit(() -> new Runner(ws, timeout, store).execute(run, specs, new AtomicBoolean(false)));
        f.get();
        return run;
    }

    public boolean stop(String runId) {
        AtomicBoolean s = stops.get(runId);
        if (s == null) {
            return false;
        }
        s.set(true);
        return true;
    }

    /**
     * Request specs for "rerun failed": fail/error results of the run plus the earlier requests whose
     * {@code @capture} values they use.
     */
    public List<RequestSpec> failedWithDependencies(RunRecord run) {
        Workspace ws = workspace.get();
        List<String> order = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        synchronized (run) {
            for (Map<String, Object> r : run.results) {
                String id = (String) r.get("id");
                order.add(id);
                String s = (String) r.get("status");
                if ("fail".equals(s) || "error".equals(s)) {
                    failed.add(id);
                }
            }
        }
        List<RequestSpec> targets = ws.byIds(failed);
        return ws.withCaptureDependencies(targets, order);
    }

    public void shutdown() {
        worker.shutdownNow();
    }
}
