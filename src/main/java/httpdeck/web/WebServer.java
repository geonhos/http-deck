package httpdeck.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import httpdeck.env.Environments;
import httpdeck.env.Masker;
import httpdeck.env.Resolver;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.parse.RequestDef;
import httpdeck.run.RunState;
import httpdeck.run.Runner;
import httpdeck.store.Report;
import httpdeck.store.RunStore;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JDK HttpServer 로 API 와 정적 파일을 제공합니다. 127.0.0.1 에서만 엽니다. */
public final class WebServer {
    private final Path root;
    private final Duration timeout;
    private final String defaultEnv;
    private final RunStore store;
    private volatile Workspace ws;
    private volatile Environments envs;
    private final Map<String, RunState> active = new ConcurrentHashMap<>();
    private final ExecutorService runExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "httpdeck-run");
        t.setDaemon(true);
        return t;
    });
    private HttpServer server;
    private volatile int port;

    public WebServer(Path root, Duration timeout, String defaultEnv) {
        this.root = root.toAbsolutePath().normalize();
        this.timeout = timeout;
        this.defaultEnv = defaultEnv;
        this.store = new RunStore(this.root);
        reload();
    }

    public synchronized void reload() {
        ws = Workspace.load(root);
        envs = Environments.load(root);
    }

    public int start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        this.port = server.getAddress().getPort(); // 요청을 받기 전에 정해 둡니다 (checkOrigin 이 씁니다).
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newFixedThreadPool(8, r -> {
            Thread t = new Thread(r, "httpdeck-web");
            t.setDaemon(true);
            return t;
        }));
        server.start();
        return this.port;
    }

    public void stop() {
        if (server != null) server.stop(0);
        runExecutor.shutdownNow();
    }

    private static final class HttpError extends RuntimeException {
        final int status;

        HttpError(int status, String msg) {
            super(msg);
            this.status = status;
        }
    }

    private static final Pattern REQ = Pattern.compile("^/api/requests/(.+)$");
    private static final Pattern RUN = Pattern.compile("^/api/runs/([A-Za-z0-9]+)(/.*)?$");
    private static final Pattern NOTE = Pattern.compile("^/results/(\\d+)/note$");

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getRawPath();
            String method = ex.getRequestMethod();
            try {
                checkOrigin(ex, method);
                if (!path.startsWith("/api/")) {
                    serveStatic(ex, path);
                    return;
                }
                Map<String, String> q = query(ex.getRequestURI().getRawQuery());
                Matcher m;
                if (path.equals("/api/ping")) {
                    json(ex, 200, Map.of("ok", true));
                } else if (path.equals("/api/tree") && method.equals("GET")) {
                    json(ex, 200, tree(q.get("env")));
                } else if (path.equals("/api/envs") && method.equals("GET")) {
                    json(ex, 200, envsJson());
                } else if (path.equals("/api/reload") && method.equals("POST")) {
                    reload();
                    json(ex, 200, tree(q.get("env")));
                } else if (path.equals("/api/runs") && method.equals("POST")) {
                    json(ex, 200, startRun(readJson(ex)));
                } else if (path.equals("/api/runs") && method.equals("GET")) {
                    json(ex, 200, Map.of("runs", runSummaries()));
                } else if ((m = REQ.matcher(path)).matches() && method.equals("GET")) {
                    json(ex, 200, requestDetail(URLDecoder.decode(m.group(1), StandardCharsets.UTF_8), q.get("env")));
                } else if ((m = RUN.matcher(path)).matches()) {
                    String id = m.group(1);
                    String rest = m.group(2) == null ? "" : m.group(2);
                    Matcher nm;
                    if (rest.isEmpty() && method.equals("GET")) {
                        json(ex, 200, runDetail(id));
                    } else if (rest.equals("/stop") && method.equals("POST")) {
                        RunState s = active.get(id);
                        if (s != null) s.stop();
                        json(ex, 200, Map.of("stopping", s != null));
                    } else if (rest.equals("/rerun-failed") && method.equals("POST")) {
                        json(ex, 200, rerunFailed(id));
                    } else if (rest.equals("/report") && method.equals("GET")) {
                        report(ex, id, q.containsKey("inline"));
                    } else if ((nm = NOTE.matcher(rest)).matches() && method.equals("PUT")) {
                        Object body = readJson(ex);
                        if (!(body instanceof Map<?, ?> bm)) throw new HttpError(400, "본문은 {note} 객체여야 합니다");
                        Object note = bm.get("note");
                        if (note != null && !(note instanceof String)) throw new HttpError(400, "note 는 문자열이어야 합니다");
                        int index;
                        try {
                            index = Integer.parseInt(nm.group(1));
                        } catch (NumberFormatException e) {
                            throw new HttpError(404, "결과 번호가 없습니다: " + nm.group(1));
                        }
                        json(ex, 200, saveNote(id, index, note == null ? "" : (String) note));
                    } else {
                        throw new HttpError(404, "없는 API 입니다: " + method + " " + path);
                    }
                } else {
                    throw new HttpError(404, "없는 API 입니다: " + method + " " + path);
                }
            } catch (HttpError e) {
                json(ex, e.status, Map.of("error", e.getMessage()));
            } catch (Json.JsonException e) {
                json(ex, 400, Map.of("error", "요청 JSON 오류: " + e.getMessage()));
            } catch (RuntimeException e) {
                json(ex, 500, Map.of("error", "서버 오류: " + e));
            }
        }
    }

    // ---------- API ----------

    private Map<String, Object> tree(String env) {
        Workspace w = ws;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("root", root.toString());
        m.put("tree", w.tree());
        m.put("tags", w.tags());
        m.put("errors", w.errors());
        m.put("count", w.requests().size());
        m.put("last", lastResults(env));
        return m;
    }

    private Map<String, Object> envsJson() {
        Environments e = envs;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("envs", e.names());
        m.put("default", defaultEnv != null && e.names().contains(defaultEnv) ? defaultEnv : null);
        m.put("hasFiles", e.hasFiles());
        m.put("files", List.of(Environments.PUBLIC_FILE, Environments.PRIVATE_FILE));
        m.put("root", root.toString());
        m.put("errors", e.errors());
        return m;
    }

    private Map<String, Object> requestDetail(String id, String env) {
        Workspace w = ws;
        Environments e = envs;
        RequestDef r = w.request(id);
        if (r == null) throw new HttpError(404, "요청을 찾을 수 없습니다: " + id);
        Masker masker = e.masker();
        Map<String, Object> m = Workspace.requestNode(r);
        m.put("raw", r.raw);
        m.put("expects", r.expects);
        m.put("implicit", r.expects.isEmpty());
        List<Object> caps = new ArrayList<>();
        for (RequestDef.Capture c : r.captures) caps.add(Map.of("var", c.var(), "path", c.path()));
        m.put("captures", caps);
        m.put("noRedirect", r.noRedirect);

        // 치환 미리보기: capture 값은 아직 없으므로, 앞 요청의 @capture 가 만드는 변수는 {{이름}} 그대로 두고 따로 표시합니다.
        // 실행 중에는 capture 값이 환경·파일 변수보다 우선하므로 환경에 자리표시 값이 있어도 마찬가지입니다.
        Set<String> produced = new LinkedHashSet<>();
        for (RequestDef p : w.requests()) {
            if (p == r) break;
            for (RequestDef.Capture c : p.captures) produced.add(c.var());
        }
        Set<String> pendingVars = new LinkedHashSet<>(new Runner(w, e, timeout).captureVarsNeeded(r, env));
        pendingVars.retainAll(produced);
        Map<String, String> placeholders = new LinkedHashMap<>();
        for (String v : pendingVars) placeholders.put(v, "{{" + v + "}}");
        Resolver res = new Resolver(placeholders, w.fileVars(r.file), e, env);
        Set<String> missing = new LinkedHashSet<>();
        Map<String, Object> preview = new LinkedHashMap<>();
        Resolver.Resolved url = res.resolve(r.url);
        missing.addAll(url.missing());
        preview.put("method", r.method);
        preview.put("url", url.masked());
        List<Object> hs = new ArrayList<>();
        for (String[] h : r.headers) {
            Resolver.Resolved n = res.resolve(h[0]), v = res.resolve(h[1]);
            missing.addAll(n.missing());
            missing.addAll(v.missing());
            hs.add(Map.of("name", n.masked(), "value", v.masked()));
        }
        preview.put("headers", hs);
        if (r.bodyFile != null) {
            preview.put("body", r.body + "  (파일 내용을 그대로 보냅니다)");
        } else {
            Resolver.Resolved b = res.resolve(r.body);
            missing.addAll(b.missing());
            preview.put("body", b.masked());
        }
        List<String> pending = new ArrayList<>(pendingVars), undefined = new ArrayList<>();
        for (String v : missing) if (!pendingVars.contains(v)) undefined.add(v);
        m.put("preview", preview);
        m.put("missing", undefined);
        m.put("pendingCaptures", pending);
        m.put("env", env);
        return castMap(masker.maskDeep(m));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) { return (Map<String, Object>) o; }

    private synchronized Map<String, Object> startRun(Object body) {
        if (!(body instanceof Map<?, ?> b)) throw new HttpError(400, "본문은 {env, selection} 객체여야 합니다");
        Object sel = b.get("selection");
        List<String> ids = new ArrayList<>();
        if (sel instanceof List<?> l) for (Object o : l) ids.add(String.valueOf(o));
        String env = b.get("env") == null ? null : String.valueOf(b.get("env"));
        String scope = b.get("scope") == null ? "선택 " + ids.size() + "개" : String.valueOf(b.get("scope"));
        return Map.of("runId", launch(env, scope, ids, null).id);
    }

    private synchronized RunState launch(String env, String scope, List<String> ids, String rerunOf) {
        if (!active.isEmpty()) throw new HttpError(409, "이미 실행 중입니다. 끝나거나 중지한 뒤 다시 실행하세요.");
        Environments e = envs;
        if (env != null && !e.names().contains(env)) throw new HttpError(400, "없는 환경입니다: " + env);
        if (env == null && !e.names().isEmpty()) throw new HttpError(400, "환경을 고르세요");
        Runner runner = new Runner(ws, e, timeout);
        List<String> ordered = runner.orderIds(ids);
        if (ordered.isEmpty()) throw new HttpError(400, "실행할 요청이 없습니다");
        RunState s = new RunState(env, scope, ordered);
        s.rerunOf = rerunOf;
        active.put(s.id, s);
        store.save(s);
        runExecutor.submit(() -> {
            try {
                runner.execute(s, store::save);
            } finally {
                store.save(s);
                active.remove(s.id);
            }
        });
        return s;
    }

    private Map<String, Object> rerunFailed(String id) {
        Map<String, Object> run = loadRun(id);
        Runner runner = new Runner(ws, envs, timeout);
        String env = run.get("env") == null ? null : String.valueOf(run.get("env"));
        List<String> ids = runner.rerunIds(env, (List<?>) run.get("results"));
        if (ids.isEmpty()) throw new HttpError(400, "다시 실행할 실패 요청이 없습니다");
        RunState s = launch(env, "실패만 다시 실행 (" + id + ")", ids, id);
        return Map.of("runId", s.id, "ids", ids);
    }

    private Map<String, Object> loadRun(String id) {
        RunState s = active.get(id);
        if (s != null) return s.toJson();
        Map<String, Object> run = store.load(id);
        if (run == null) throw new HttpError(404, "실행 기록을 찾을 수 없습니다: " + id);
        return run;
    }

    private Map<String, Object> runDetail(String id) {
        Map<String, Object> run = loadRun(id);
        run.put("compare", RunStore.compare(run, store.all()));
        return castMap(envs.masker().maskDeep(run));
    }

    private List<Object> runSummaries() {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> r : store.all()) {
            RunState s = active.get(String.valueOf(r.get("id")));
            out.add(RunStore.summary(s != null ? s.toJson() : r));
        }
        return out;
    }

    private Map<String, Object> lastResults(String env) {
        return RunStore.lastResults(env, store.all());
    }

    private Map<String, Object> saveNote(String id, int index, String note) {
        String masked = envs.masker().mask(note);
        RunState s = active.get(id);
        if (s != null) {
            try {
                s.setNote(index, masked);
            } catch (IndexOutOfBoundsException e) {
                throw new HttpError(404, e.getMessage());
            }
            store.save(s);
        } else if (!store.saveNote(id, index, masked)) {
            throw new HttpError(404, "실행 기록이나 결과를 찾을 수 없습니다");
        }
        return Map.of("saved", true);
    }

    private void report(HttpExchange ex, String id, boolean inline) throws IOException {
        Map<String, Object> run = loadRun(id);
        String html = envs.masker().mask(Report.html(run, RunStore.compare(run, store.all()), envs.masker()));
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        if (!inline) ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"httpdeck-report-" + id + ".html\"");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
    }

    // ---------- 도우미 ----------

    /**
     * DNS 리바인딩과 다른 사이트의 요청(CSRF)을 막습니다.
     * Host 는 이 서버의 루프백 주소여야 하고, 상태를 바꾸는 요청에 Origin 이 있으면 같은 출처여야 합니다.
     */
    private void checkOrigin(HttpExchange ex, String method) {
        String host = ex.getRequestHeaders().getFirst("Host");
        if (host == null || !isLocal(host.trim().toLowerCase(), "", port)) throw new HttpError(403, "허용하지 않는 Host 입니다");
        if (method.equals("GET") || method.equals("HEAD")) return;
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && !isLocal(origin.trim().toLowerCase(), "http://", port)) {
            throw new HttpError(403, "다른 출처에서 온 요청은 허용하지 않습니다");
        }
    }

    static boolean isLocal(String value, String scheme, int port) {
        for (String h : List.of("127.0.0.1", "localhost", "[::1]")) {
            if (value.equals(scheme + h + ":" + port)) return true;
            if (port == 80 && value.equals(scheme + h)) return true; // 기본 포트면 브라우저가 포트를 생략합니다.
        }
        return false;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return m;
        for (String p : raw.split("&")) {
            int i = p.indexOf('=');
            String k = URLDecoder.decode(i < 0 ? p : p.substring(0, i), StandardCharsets.UTF_8);
            String v = i < 0 ? "" : URLDecoder.decode(p.substring(i + 1), StandardCharsets.UTF_8);
            if (!v.isEmpty() || i < 0) m.put(k, v);
        }
        return m;
    }

    private static Object readJson(HttpExchange ex) throws IOException {
        String s = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        return s.isBlank() ? Map.of() : Json.parse(s);
    }

    private static void json(HttpExchange ex, int status, Object body) throws IOException {
        byte[] b = Json.write(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, b.length);
        ex.getResponseBody().write(b);
    }

    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8", "js", "text/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8", "svg", "image/svg+xml");

    private void serveStatic(HttpExchange ex, String path) throws IOException {
        if (path.equals("/")) path = "/index.html";
        if (path.contains("..") || !path.matches("/[A-Za-z0-9._-]+")) {
            json(ex, 404, Map.of("error", "없는 파일입니다"));
            return;
        }
        try (InputStream in = WebServer.class.getResourceAsStream("/web" + path)) {
            if (in == null) {
                json(ex, 404, Map.of("error", "없는 파일입니다"));
                return;
            }
            byte[] b = in.readAllBytes();
            String ext = path.substring(path.lastIndexOf('.') + 1);
            ex.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(ext, "application/octet-stream"));
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
        }
    }
}
