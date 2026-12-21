package httpdeck.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import httpdeck.env.Environments;
import httpdeck.env.Masker;
import httpdeck.env.Variables;
import httpdeck.group.Folder;
import httpdeck.group.Profiles;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.json.JsonException;
import httpdeck.parse.Capture;
import httpdeck.parse.Header;
import httpdeck.parse.HttpFile;
import httpdeck.parse.ParseError;
import httpdeck.parse.RequestSpec;
import httpdeck.run.RerunPlanner;
import httpdeck.run.Runner;
import httpdeck.store.ReportWriter;
import httpdeck.store.ResultEntry;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local web server: JSON API from DESIGN 10.8 / CONTRACT plus the static UI from classpath {@code /web/}. */
public final class WebServer {
    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8", "css", "text/css; charset=utf-8",
            "js", "text/javascript; charset=utf-8", "json", "application/json; charset=utf-8",
            "svg", "image/svg+xml", "png", "image/png", "ico", "image/x-icon");

    private final Path root;
    private final int requestedPort;
    private final String defaultEnv;
    private final Duration timeout;
    private final RunStore store;
    private volatile Workspace workspace;
    private volatile Environments envs;
    private HttpServer server;
    private final ExecutorService runExecutor = Executors.newSingleThreadExecutor(daemon("httpdeck-run"));

    private final Object runLock = new Object();
    private RunRecord activeRun;
    private Runner activeRunner;
    /** Striped by run id: held across load-modify-save of notes and across the runner's saves, so no update is lost. */
    private final Object[] recordLocks = new Object[64];

    /** Thrown by handlers to answer with an error status and {@code {"error": message}}. */
    private static final class ApiError extends RuntimeException {
        final int status;

        ApiError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    public WebServer(Path root, int port, String defaultEnv, Duration timeout) {
        this.root = root.toAbsolutePath().normalize();
        this.requestedPort = port;
        this.defaultEnv = defaultEnv;
        this.timeout = timeout;
        this.store = new RunStore(this.root);
        Arrays.setAll(recordLocks, i -> new Object());
        reload();
    }

    public void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), requestedPort), 0);
        server.setExecutor(Executors.newCachedThreadPool(daemon("httpdeck-http")));
        server.createContext("/", this::handle);
        server.start();
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String url() {
        return "http://127.0.0.1:" + port() + "/";
    }

    public void stop() {
        Runner r;
        synchronized (runLock) {
            r = activeRunner;
        }
        if (r != null) {
            r.stop();
        }
        server.stop(0);
        runExecutor.shutdownNow();
    }

    private static java.util.concurrent.ThreadFactory daemon(String name) {
        return r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        };
    }

    private void reload() {
        workspace = Workspace.load(root);
        envs = Environments.load(root);
    }

    // ---- dispatch ----

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String refused = refusal(ex);
            if (refused != null) {
                sendJson(ex, 403, Json.obj("error", refused));
                return;
            }
            String path = ex.getRequestURI().getRawPath();
            if (path.equals("/api") || path.startsWith("/api/")) {
                try {
                    Object body = api(ex, path.substring(Math.min(path.length(), 5)));
                    if (body != null) {
                        sendJson(ex, 200, body);
                    }
                } catch (ApiError e) {
                    sendJson(ex, e.status, Json.obj("error", e.getMessage()));
                } catch (JsonException e) {
                    sendJson(ex, 400, Json.obj("error", "요청 본문이 올바른 JSON이 아닙니다: " + e.getMessage()));
                } catch (RuntimeException e) {
                    sendJson(ex, 500, Json.obj("error", envs.masker().mask(String.valueOf(e))));
                }
            } else {
                serveStatic(ex, path);
            }
        }
    }

    /** Why the request is refused (DNS rebinding or cross-site request), or null if it may proceed. */
    private String refusal(HttpExchange ex) {
        String host = ex.getRequestHeaders().getFirst("Host");
        int port = port();
        if (host == null || !Set.of("127.0.0.1:" + port, "localhost:" + port, "[::1]:" + port).contains(host.toLowerCase(Locale.ROOT))) {
            return "허용하지 않는 Host입니다: " + host;
        }
        String method = ex.getRequestMethod();
        if (method.equals("GET") || method.equals("HEAD")) {
            return null;
        }
        String type = ex.getRequestHeaders().getFirst("Content-Type");
        if (type == null || !type.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            return "Content-Type은 application/json이어야 합니다.";
        }
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && !origin.equals("http://127.0.0.1:" + port) && !origin.equals("http://localhost:" + port)) {
            return "허용하지 않는 Origin입니다: " + origin;
        }
        return null;
    }

    private Object api(HttpExchange ex, String rest) throws IOException {
        String[] raw = rest.isEmpty() ? new String[0] : rest.split("/", -1);
        String[] seg = new String[raw.length];
        for (int i = 0; i < raw.length; i++) {
            seg[i] = percentDecode(raw[i]);
        }
        String method = ex.getRequestMethod();
        if (seg.length == 1 && seg[0].equals("tree")) {
            require(method, "GET");
            return tree();
        }
        if (seg.length == 1 && seg[0].equals("reload")) {
            require(method, "POST");
            reload();
            return tree();
        }
        if (seg.length == 1 && seg[0].equals("envs")) {
            require(method, "GET");
            return envsJson();
        }
        if (seg.length == 2 && seg[0].equals("requests")) {
            require(method, "GET");
            String env = query(ex, "env");
            return requestDetail(seg[1], env == null ? defaultEnv : env);
        }
        if (seg.length >= 1 && seg[0].equals("runs")) {
            if (seg.length == 1) {
                if (method.equals("GET")) {
                    List<Object> runs = new ArrayList<>();
                    store.list().forEach(s -> runs.add(s.toJson()));
                    return Json.obj("runs", runs);
                }
                require(method, "POST");
                return startFromBody(readJson(ex));
            }
            String id = seg[1];
            if (seg.length == 2) {
                require(method, "GET");
                RunRecord rec = findRun(id);
                Map<String, Object> json = rec.toJson();
                json.put("comparison", store.comparison(rec));
                return json;
            }
            if (seg.length == 3 && seg[2].equals("rerun-failed")) {
                require(method, "POST");
                RunRecord rec = findRun(id);
                if (!rec.overrideNames.isEmpty()) {
                    throw new ApiError(400, "--var 값으로 실행한 기록은 UI에서 다시 실행할 수 없습니다. CLI로 다시 실행해 주십시오.");
                }
                Map<String, String> vars = Map.of();
                if (rec.profile != null) {
                    try {
                        Profiles.Profile profile = Profiles.load(root).get(rec.profile);
                        if (profile == null) {
                            throw new ApiError(400, "프로필 '" + rec.profile + "'이(가) 더 이상 없어 다시 실행할 수 없습니다.");
                        }
                        vars = profile.vars();
                    } catch (Profiles.ProfileException e) {
                        throw new ApiError(400, "프로필을 읽을 수 없어 다시 실행할 수 없습니다: " + e.getMessage());
                    }
                }
                List<RequestSpec> specs = RerunPlanner.plan(rec, workspace, envs, vars);
                if (specs.isEmpty()) {
                    throw new ApiError(400, "다시 실행할 실패 요청이 없습니다.");
                }
                return Json.obj("runId", startRun(rec.env, "실패만 다시 실행 (" + rec.id + ")", specs, rec.profile, vars));
            }
            if (seg.length == 3 && seg[2].equals("stop")) {
                require(method, "POST");
                findRun(id);
                synchronized (runLock) {
                    if (activeRunner != null && activeRun.id.equals(id)) {
                        activeRunner.stop();
                    }
                }
                return Json.obj("ok", true);
            }
            if (seg.length == 5 && seg[2].equals("results") && seg[4].equals("note")) {
                require(method, "PUT");
                saveNote(id, seg[3], readJson(ex));
                return Json.obj("ok", true);
            }
            if (seg.length == 3 && seg[2].equals("report")) {
                require(method, "GET");
                RunRecord rec = findRun(id);
                byte[] html = ReportWriter.write(rec, store.comparison(rec), envs.masker()).getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"httpdeck-" + rec.id + ".html\"");
                send(ex, 200, html);
                return null;
            }
        }
        throw new ApiError(404, "알 수 없는 API입니다: " + method + " /api/" + rest);
    }

    private static void require(String actual, String expected) {
        if (!actual.equals(expected)) {
            throw new ApiError(405, expected + " 메서드만 지원합니다.");
        }
    }

    // ---- tree, envs, request detail ----

    private Map<String, Object> tree() {
        Workspace ws = workspace;
        Masker masker = envs.masker();
        Map<String, Map<String, Object>> last = store.lastResults();
        List<Object> errors = new ArrayList<>();
        ws.parseErrors().forEach(e -> errors.add(errorJson(e)));
        return Json.obj(
                "root", ws.root().toString(),
                "empty", ws.isEmpty(),
                "tags", ws.tags(),
                "parseErrors", errors,
                "nodes", children(ws.tree(), masker, last));
    }

    private List<Object> children(Folder folder, Masker masker, Map<String, Map<String, Object>> last) {
        List<Object> nodes = new ArrayList<>();
        for (Folder f : folder.folders()) {
            nodes.add(Json.obj("type", "folder", "name", f.name(), "path", f.path(), "children", children(f, masker, last)));
        }
        for (HttpFile file : folder.files()) {
            List<Object> reqs = new ArrayList<>();
            for (RequestSpec r : file.requests()) {
                reqs.add(Json.obj("type", "request", "id", r.id(), "name", r.name(), "method", r.method(),
                        "url", masker.mask(r.url()), "tags", r.tags(), "line", (long) r.line(),
                        "runnable", r.runnable(), "error", r.error() == null ? null : errorJson(r.error()),
                        "warnings", r.warnings(), "lastResult", last.get(r.id())));
            }
            nodes.add(Json.obj("type", "file", "name", file.name(), "path", file.path(),
                    "hasErrors", !file.errors().isEmpty(), "children", reqs));
        }
        return nodes;
    }

    private static Map<String, Object> errorJson(ParseError e) {
        return Json.obj("file", e.file(), "line", (long) e.line(), "message", e.message());
    }

    private Map<String, Object> envsJson() {
        Environments e = envs;
        return Json.obj("envs", e.names(), "publicFile", e.hasPublicFile(), "privateFile", e.hasPrivateFile(),
                "requiredFiles", List.of(Environments.PUBLIC_FILE, Environments.PRIVATE_FILE), "defaultEnv", defaultEnv,
                "warnings", e.warnings());
    }

    private Map<String, Object> requestDetail(String id, String env) {
        Workspace ws = workspace;
        Environments e = envs;
        Masker masker = e.masker();
        RequestSpec r = ws.request(id);
        if (r == null) {
            throw new ApiError(404, "요청을 찾을 수 없습니다: " + id);
        }
        Variables vars = e.variables(e.has(env) ? env : null, ws.fileVars(r), Map.of());
        Set<String> unresolved = new LinkedHashSet<>();
        String url = substitute(vars, r.url(), unresolved);
        List<Object> headers = new ArrayList<>();
        for (Header h : r.headers()) {
            headers.add(Json.obj("name", masker.mask(substitute(vars, h.name(), unresolved)),
                    "value", masker.mask(substitute(vars, h.value(), unresolved))));
        }
        String body = r.body() == null ? null : substitute(vars, r.body(), unresolved);
        if (r.bodyFile() != null) {
            try {
                body = Workspace.bodyText(ws.readBodyFile(r));
            } catch (Workspace.OutsideRootException ex) {
                body = "< " + r.bodyFile() + " (" + ex.getMessage() + ")";
            } catch (IOException ex) {
                body = "< " + r.bodyFile() + " (파일을 읽을 수 없습니다)";
            }
        }
        Set<String> captureSupplied = ws.captureVars();
        List<String> missing = new ArrayList<>();
        List<String> fromCapture = new ArrayList<>();
        for (String name : unresolved) {
            (captureSupplied.contains(name) ? fromCapture : missing).add(name);
        }
        List<Object> expects = new ArrayList<>();
        if (r.expects().isEmpty()) {
            expects.add(Json.obj("text", "status < 400", "implicit", true));
        }
        r.expects().forEach(x -> expects.add(Json.obj("text", x.text(), "implicit", false)));
        List<Object> captures = new ArrayList<>();
        for (Capture c : r.captures()) {
            captures.add(Json.obj("var", c.var(), "path", c.path().text()));
        }
        return Json.obj(
                "id", r.id(), "name", r.name(), "file", r.file(), "line", (long) r.line(), "tags", r.tags(),
                "raw", masker.mask(r.raw()), "runnable", r.runnable(),
                "error", r.error() == null ? null : errorJson(r.error()), "warnings", r.warnings(),
                "expects", expects, "captures", captures,
                "preview", Json.obj("method", r.method(), "url", masker.mask(url), "headers", headers, "body", masker.mask(body)),
                "missingVars", missing, "captureVars", fromCapture);
    }

    private static String substitute(Variables vars, String text, Set<String> unresolved) {
        Variables.Result result = vars.substitute(text);
        unresolved.addAll(result.missing());
        return result.text();
    }

    // ---- runs ----

    private Map<String, Object> startFromBody(Object body) {
        if (!(body instanceof Map<?, ?> m)) {
            throw new ApiError(400, "요청 본문은 {env, ids, scope} 객체여야 합니다.");
        }
        Object env = m.get("env");
        if (env != null && !(env instanceof String)) {
            throw new ApiError(400, "env는 문자열이거나 null이어야 합니다.");
        }
        if (env != null && !envs.has((String) env)) {
            throw new ApiError(400, "알 수 없는 환경입니다: " + env);
        }
        List<String> ids = new ArrayList<>();
        if (m.get("ids") instanceof List<?> list) {
            list.forEach(o -> ids.add(String.valueOf(o)));
        }
        List<RequestSpec> specs = workspace.inTreeOrder(ids);
        if (specs.isEmpty()) {
            throw new ApiError(400, "실행할 요청이 없습니다.");
        }
        Object scope = m.get("scope");
        return Json.obj("runId", startRun((String) env, scope == null ? "선택한 " + specs.size() + "개" : scope.toString(), specs, null, Map.of()));
    }

    private String startRun(String env, String scope, List<RequestSpec> specs, String profile, Map<String, String> vars) {
        RunRecord rec;
        synchronized (runLock) {
            if (activeRunner != null) {
                throw new ApiError(409, "이미 실행 중입니다. 끝나거나 중지한 뒤 다시 실행하세요.");
            }
            rec = Runner.newRecord(env, scope, specs);
            rec.profile = profile;
            Runner runner = new Runner(workspace, envs, env, vars, timeout);
            activeRun = rec;
            activeRunner = runner;
            runExecutor.submit(() -> {
                try {
                    runner.run(rec, specs, this::save);
                } catch (RuntimeException e) {
                    System.err.println("실행 중 오류: " + e);
                } finally {
                    save(rec);
                    synchronized (runLock) {
                        activeRunner = null;
                    }
                }
            });
        }
        save(rec);
        return rec.id;
    }

    private Object lockOf(String runId) {
        return recordLocks[Math.floorMod(runId.hashCode(), recordLocks.length)];
    }

    private void save(RunRecord rec) {
        try {
            synchronized (lockOf(rec.id)) {
                store.save(rec);
            }
        } catch (IOException e) {
            System.err.println("실행 기록을 저장하지 못했습니다: " + e.getMessage());
        }
    }

    private RunRecord findRun(String id) throws IOException {
        synchronized (runLock) {
            if (activeRun != null && activeRun.id.equals(id)) {
                return activeRun;
            }
        }
        RunRecord rec = store.load(id);
        if (rec == null) {
            throw new ApiError(404, "실행 기록을 찾을 수 없습니다: " + id);
        }
        return rec;
    }

    private void saveNote(String id, String indexText, Object body) throws IOException {
        if (!(body instanceof Map<?, ?> m) || !(m.get("note") instanceof String note)) {
            throw new ApiError(400, "요청 본문은 {\"note\": \"...\"} 이어야 합니다.");
        }
        int index;
        try {
            index = Integer.parseInt(indexText);
        } catch (NumberFormatException e) {
            throw new ApiError(400, "결과 번호가 잘못되었습니다: " + indexText);
        }
        synchronized (lockOf(id)) {
            RunRecord rec = findRun(id);
            synchronized (rec) {
                if (index < 0 || index >= rec.results.size()) {
                    throw new ApiError(404, "결과 번호가 범위를 벗어났습니다: " + index);
                }
                ResultEntry entry = rec.results.get(index);
                entry.note = envs.masker().mask(note);
            }
            store.save(rec);
        }
    }

    // ---- helpers ----

    private void serveStatic(HttpExchange ex, String path) throws IOException {
        if (!ex.getRequestMethod().equals("GET") && !ex.getRequestMethod().equals("HEAD")) {
            send(ex, 405, "Method Not Allowed".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String p = path.equals("/") ? "/index.html" : percentDecode(path);
        if (p.contains("..") || p.contains("\\")) {
            send(ex, 404, "Not Found".getBytes(StandardCharsets.UTF_8));
            return;
        }
        try (InputStream in = WebServer.class.getResourceAsStream("/web" + p)) {
            if (in == null) {
                ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                send(ex, 404, ("찾을 수 없습니다: " + p).getBytes(StandardCharsets.UTF_8));
                return;
            }
            String ext = p.substring(p.lastIndexOf('.') + 1);
            ex.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(ext, "application/octet-stream"));
            ex.getResponseHeaders().set("Cache-Control", "no-cache");
            send(ex, 200, in.readAllBytes());
        }
    }

    private static Object readJson(HttpExchange ex) throws IOException {
        String text = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        return text.isBlank() ? null : Json.parse(text);
    }

    private static String query(HttpExchange ex, String name) {
        String q = ex.getRequestURI().getRawQuery();
        if (q == null) {
            return null;
        }
        for (String part : q.split("&")) {
            int eq = part.indexOf('=');
            String k = percentDecode(eq < 0 ? part : part.substring(0, eq));
            if (k.equals(name)) {
                String v = eq < 0 ? "" : percentDecode(part.substring(eq + 1).replace('+', ' '));
                return v.isEmpty() ? null : v;
            }
        }
        return null;
    }

    /** Decodes %XX escapes as UTF-8; '+' is left alone (path semantics). */
    static String percentDecode(String s) {
        if (s.indexOf('%') < 0) {
            return s;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '%' && i + 2 < s.length()) {
                try {
                    out.write(Integer.parseInt(s.substring(i + 1, i + 3), 16));
                    i += 2;
                    continue;
                } catch (NumberFormatException ignored) {
                    // keep the literal '%'
                }
            }
            int cp = s.codePointAt(i);
            byte[] b = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
            out.write(b, 0, b.length);
            i += Character.charCount(cp) - 1;
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        send(ex, status, Json.write(body).getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, byte[] bytes) throws IOException {
        boolean head = ex.getRequestMethod().equals("HEAD");
        ex.sendResponseHeaders(status, head ? -1 : bytes.length == 0 ? -1 : bytes.length);
        if (!head && bytes.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        }
    }
}
