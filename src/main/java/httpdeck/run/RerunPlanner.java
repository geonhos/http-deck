package httpdeck.run;

import httpdeck.env.Environments;
import httpdeck.env.Variables;
import httpdeck.group.Workspace;
import httpdeck.parse.Capture;
import httpdeck.parse.Header;
import httpdeck.parse.RequestSpec;
import httpdeck.store.ResultEntry;
import httpdeck.store.RunRecord;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Chooses what "rerun failed" runs: failed requests plus the earlier requests that capture variables they use. */
public final class RerunPlanner {
    private RerunPlanner() {
    }

    /** Requests to rerun in tree order; empty if the run has no fail or error result. */
    public static List<RequestSpec> plan(RunRecord run, Workspace ws, Environments envs) {
        return plan(run, ws, envs, Map.of());
    }

    /** Like {@link #plan(RunRecord, Workspace, Environments)}, resolving variables with the run's profile vars on top. */
    public static List<RequestSpec> plan(RunRecord run, Workspace ws, Environments envs, Map<String, String> overrides) {
        List<String> order = new ArrayList<>();
        Set<String> needed = new LinkedHashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        synchronized (run) {
            for (ResultEntry r : run.results) {
                order.add(r.requestId);
                if ((r.status.equals("fail") || r.status.equals("error")) && ws.request(r.requestId) != null) {
                    needed.add(r.requestId);
                    queue.add(r.requestId);
                }
            }
        }
        while (!queue.isEmpty()) {
            String id = queue.poll();
            RequestSpec spec = ws.request(id);
            int pos = order.indexOf(id);
            for (String var : usedVars(spec, envs.variables(run.env, overrides, ws.fileVars(spec), Map.of()))) {
                for (int i = pos - 1; i >= 0; i--) {
                    RequestSpec producer = ws.request(order.get(i));
                    if (producer != null && producer.captures().stream().map(Capture::var).anyMatch(var::equals)) {
                        if (needed.add(producer.id())) {
                            queue.add(producer.id());
                        }
                        break;
                    }
                }
            }
        }
        return ws.inTreeOrder(needed);
    }

    /** Variables referenced by the request, following file and env values that reference other variables. */
    static Set<String> usedVars(RequestSpec spec, Variables vars) {
        List<String> texts = new ArrayList<>();
        texts.add(spec.url());
        for (Header h : spec.headers()) {
            texts.add(h.name());
            texts.add(h.value());
        }
        texts.add(spec.body());
        Set<String> used = new LinkedHashSet<>();
        Deque<String> pending = new ArrayDeque<>();
        texts.forEach(t -> pending.addAll(Variables.referencedNames(t)));
        while (!pending.isEmpty()) {
            String name = pending.poll();
            if (used.add(name)) {
                pending.addAll(Variables.referencedNames(vars.lookup(name)));
            }
        }
        return used;
    }
}
