package httpdeck.web;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import httpdeck.env.EnvConfig;
import httpdeck.env.Masker;
import httpdeck.env.Resolver;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.parse.RequestSpec;
import httpdeck.run.RunManager;
import httpdeck.run.Runner;
import httpdeck.store.Report;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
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
import java.util.concurrent.Executors;

/** Serves the web UI and the JSON API on 127.0.0.1 with the JDK HttpServer. */
public final class WebServer {
    private final Path root;
    private final String defaultEnv;
    private volatile Workspace ws;
    private final RunStore store;
    private final RunManager runs;
    private HttpServer server;
    private volatile int port;

    public WebServer(Path root, String defaultEnv, Duration timeout) {
        this.root = root.toAbsolutePath().normalize();
        this.defaultEnv = defaultEnv;
        this.ws = Workspace.load(this.root);
        this.store = new RunStore(this.root);
        this.runs = new RunManager(() -> ws, store, timeout);
    }

    public int start(int port) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        // Known before start(), so the first request already passes the Host check.
        this.port = server.getAddress().getPort();
        server.start();
        return this.port;
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
        }
        runs.shutdown();
    }

    private void handle(HttpExchange ex) {
        try (ex) {
            String path = ex.getRequestURI().getRawPath();
            try {
                checkSameOrigin(ex);
                if (path.startsWith("/api/")) {
                    api(ex, path.substring(5));
                } else {
                    staticFile(ex, path);
                }
            } catch (HttpError e) {
                sendJson(ex, e.status, Json.obj("error", e.getMessage()));
            } catch (Json.JsonException e) {
                sendJson(ex, 400, Json.obj("error", "JSON 형식이 잘못되었습니다: " + e.getMessage()));
            } catch (RuntimeException e) {
                e.printStackTrace();
                sendJson(ex, 500, Json.obj("error", "서버 오류: " + e));
            }
        } catch (IOException e) {
            // client went away
        }
    }

    /**
     * Blocks other web sites. The server only listens on 127.0.0.1, but a page the QA opens elsewhere can still
     * send requests to it (CSRF), or read from it through a DNS name that points at 127.0.0.1 (DNS rebinding).
     * So the Host header must name this server, and a state-changing request that carries an Origin must come
     * from this server's own pages.
     */
    private void checkSameOrigin(HttpExchange ex) {
        String host = ex.getRequestHeaders().getFirst("Host");
        if (host == null || !allowedHosts().contains(host.toLowerCase(java.util.Locale.ROOT))) {
            throw new HttpError(403, "허용하지 않는 Host입니다: " + host);
        }
        String method = ex.getRequestMethod();
        if (method.equals("GET") || method.equals("HEAD")) {
            return;
        }
        String origin = ex.getRequestHeaders().getFirst("Origin");
        if (origin != null && !allowedHosts().contains(stripScheme(origin.toLowerCase(java.util.Locale.ROOT)))) {
            throw new HttpError(403, "다른 사이트에서 온 요청은 받지 않습니다: " + origin);
        }
    }

    private Set<String> allowedHosts() {
        return Set.of("127.0.0.1:" + port, "localhost:" + port, "[::1]:" + port);
    }

    private static String stripScheme(String origin) {
        return origin.startsWith("http://") ? origin.substring("http://".length()) : "";
    }

    private static final class HttpError extends RuntimeException {
        final int status;

        HttpError(int status, String message) {
            super(message);
            this.status = status;
        }
    }

    // ------------------------------------------------------------------ API

    private void api(HttpExchange ex, String rest) throws IOException {
        String method = ex.getRequestMethod();
        String[] parts = rest.split("/", -1);
        for (int i = 0; i < parts.length; i++) {
            parts[i] = URLDecoder.decode(parts[i].replace("+", "%2B"), StandardCharsets.UTF_8);
        }
        Map<String, String> query = query(ex.getRequestURI().getRawQuery());
        String first = parts[0];

        if (first.equals("ping") && method.equals("GET")) {
            sendJson(ex, 200, Json.obj("ok", true));
        } else if (first.equals("tree") && method.equals("GET")) {
            sendJson(ex, 200, ws.treeJson());
        } else if (first.equals("envs") && method.equals("GET")) {
            sendJson(ex, 200, envs());
        } else if (first.equals("reload") && method.equals("POST")) {
            ws = Workspace.load(root);
            sendJson(ex, 200, ws.treeJson());
        } else if (first.equals("requests") && parts.length == 2 && method.equals("GET")) {
            sendJson(ex, 200, requestDetail(parts[1], query.get("env")));
        } else if (first.equals("runs")) {
            runsApi(ex, method, parts);
        } else {
            throw new HttpError(404, "없는 API입니다: " + method + " /api/" + rest);
        }
    }

    private Map<String, Object> envs() {
        EnvConfig env = ws.env;
        List<String> names = env.names();
        String dflt = defaultEnv != null && names.contains(defaultEnv) ? defaultEnv : names.isEmpty() ? null : names.getFirst();
        return Json.obj("envs", names, "default", dflt,
                "hasPublicFile", env.hasPublicFile, "hasPrivateFile", env.hasPrivateFile,
                "files", List.of(EnvConfig.PUBLIC_FILE, EnvConfig.PRIVATE_FILE),
                "errors", env.errors, "root", root.toString());
    }

    private Map<String, Object> requestDetail(String id, String envName) {
        Workspace w = ws;
        RequestSpec r = w.byId.get(id);
        if (r == null) {
            throw new HttpError(404, "요청을 찾을 수 없습니다: " + id);
        }
        Masker masker = w.masker;
        Resolver resolver = new Resolver(Map.of(), r.fileVars, w.env.vars(envName));
        Set<String> missing = new LinkedHashSet<>();
        Resolver.Result url = resolver.resolve(r.url);
        missing.addAll(url.missing());
        List<Object> headers = new ArrayList<>();
        for (RequestSpec.Header h : r.headers) {
            Resolver.Result n = resolver.resolve(h.name());
            Resolver.Result v = resolver.resolve(h.value());
            missing.addAll(n.missing());
            missing.addAll(v.missing());
            headers.add(List.of(masker.mask(n.masked()), masker.mask(v.masked())));
        }
        String bodyMasked;
        String bodyNote = null;
        try {
            Resolver.Result body = resolver.resolve(inlineForPreview(r));
            missing.addAll(body.missing());
            bodyMasked = masker.mask(body.masked());
        } catch (IOException e) {
            bodyMasked = masker.mask(r.body);
            bodyNote = "본문 파일을 읽을 수 없습니다: " + e.getMessage();
        }
        Set<String> captured = w.capturedVarNames();
        List<String> undefined = new ArrayList<>();
        List<String> fromCapture = new ArrayList<>();
        for (String m : missing) {
            if (!m.startsWith("$") && captured.contains(m)) {
                fromCapture.add(m);
            } else {
                undefined.add(m);
            }
        }
        Map<String, Object> m = r.summaryJson();
        m.put("url", masker.mask(r.url));
        m.put("raw", masker.mask(r.raw));
        List<Object> expects = new ArrayList<>();
        for (String x : r.expectSources) {
            expects.add(masker.mask(x));
        }
        m.put("expects", expects);
        m.put("implicit", r.expects.isEmpty());
        List<Object> caps = new ArrayList<>();
        for (RequestSpec.Capture c : r.captures) {
            caps.add(Json.obj("var", c.var(), "path", c.path()));
        }
        m.put("captures", caps);
        m.put("noRedirect", r.noRedirect);
        m.put("preview", Json.obj("method", r.method, "url", masker.mask(url.masked()), "headers", headers,
                "body", bodyMasked, "bodyNote", bodyNote, "undefined", undefined, "fromCapture", fromCapture,
                "env", envName));
        return m;
    }

    private static String inlineForPreview(RequestSpec r) throws IOException {
        return Runner.inlineFiles(r);
    }

    private void runsApi(HttpExchange ex, String method, String[] parts) throws IOException {
        if (parts.length == 1) {
            if (method.equals("GET")) {
                List<Object> list = new ArrayList<>();
                for (RunRecord r : store.list()) {
                    list.add(r.summaryJson());
                }
                sendJson(ex, 200, Json.obj("runs", list));
                return;
            }
            if (method.equals("POST")) {
                Map<String, Object> body = jsonBody(ex);
                String env = Json.str(body, "env");
                if (env != null && !env.isEmpty() && !ws.env.has(env)) {
                    throw new HttpError(400, "없는 환경입니다: " + env);
                }
                Object selection = body.get("selection");
                List<RequestSpec> specs;
                try {
                    specs = ws.resolve(selection);
                } catch (IllegalArgumentException e) {
                    throw new HttpError(400, e.getMessage());
                }
                if (specs.isEmpty()) {
                    throw new HttpError(400, "실행할 요청이 없습니다");
                }
                String scope = scopeLabel(selection, specs.size());
                RunRecord run = runs.start(env, scope, specs, null);
                sendJson(ex, 200, Json.obj("runId", run.id, "total", specs.size()));
                return;
            }
            throw new HttpError(405, "허용하지 않는 메서드입니다");
        }
        RunRecord run = store.get(parts[1]);
        if (run == null) {
            throw new HttpError(404, "실행 기록을 찾을 수 없습니다: " + parts[1]);
        }
        if (parts.length == 2 && method.equals("GET")) {
            Map<String, Object> m = run.toJson();
            Map<String, Object> progress;
            synchronized (run) {
                Map<String, Object> cur = run.current >= 0 ? run.result(run.current) : null;
                progress = Json.obj("done", run.doneCount(), "total", run.results.size(),
                        "current", cur == null ? null : cur.get("name"), "currentIndex", run.current);
            }
            m.put("progress", progress);
            m.put("compare", store.compare(run));
            sendJson(ex, 200, m);
        } else if (parts.length == 3 && parts[2].equals("rerun-failed") && method.equals("POST")) {
            List<RequestSpec> specs = runs.failedWithDependencies(run);
            if (specs.isEmpty()) {
                throw new HttpError(400, "다시 실행할 실패 요청이 없습니다");
            }
            RunRecord next = runs.start(run.env, "실패만 다시 실행 (" + specs.size() + "개)", specs, run.id);
            List<Object> ids = new ArrayList<>();
            for (RequestSpec s : specs) {
                ids.add(s.id);
            }
            sendJson(ex, 200, Json.obj("runId", next.id, "total", specs.size(), "ids", ids));
        } else if (parts.length == 3 && parts[2].equals("stop") && method.equals("POST")) {
            boolean stopped = runs.stop(run.id);
            sendJson(ex, 200, Json.obj("stopping", stopped));
        } else if (parts.length == 3 && parts[2].equals("report") && method.equals("GET")) {
            String html = Report.html(run, store.compare(run));
            byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            String fn = "httpdeck-report-" + run.fileName.replace(".json", "") + ".html";
            if (!"1".equals(query(ex.getRequestURI().getRawQuery()).get("inline"))) {
                ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + fn + "\"");
            }
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        } else if (parts.length == 5 && parts[2].equals("results") && parts[4].equals("note") && method.equals("PUT")) {
            int index;
            try {
                index = Integer.parseInt(parts[3]);
            } catch (NumberFormatException e) {
                throw new HttpError(400, "결과 번호가 잘못되었습니다");
            }
            Map<String, Object> body = jsonBody(ex);
            String note = Json.str(body, "note");
            synchronized (run) {
                Map<String, Object> res = run.result(index);
                if (res == null) {
                    throw new HttpError(404, "결과를 찾을 수 없습니다: " + index);
                }
                res.put("note", ws.masker.mask(note == null ? "" : note));
            }
            store.save(run);
            sendJson(ex, 200, Json.obj("ok", true, "index", index, "savedAt", System.currentTimeMillis()));
        } else {
            throw new HttpError(404, "없는 API입니다");
        }
    }

    private static String scopeLabel(Object selection, int count) {
        Map<String, Object> m = Json.asMap(selection);
        if (m != null) {
            String label = Json.str(m, "label");
            if (label != null && !label.isBlank()) {
                return label;
            }
            String kind = Json.str(m, "kind");
            if ("tags".equals(kind)) {
                return "태그: " + String.join(", ", strs(Json.asList(m.get("tags"))));
            }
            if ("path".equals(kind)) {
                return "경로: " + Json.str(m, "path");
            }
            if ("ids".equals(kind)) {
                return "선택한 " + count + "개";
            }
        }
        return "전체";
    }

    private static List<String> strs(List<Object> l) {
        List<String> out = new ArrayList<>();
        if (l != null) {
            for (Object o : l) {
                out.add(String.valueOf(o));
            }
        }
        return out;
    }

    private static Map<String, Object> jsonBody(HttpExchange ex) throws IOException {
        String text;
        try (InputStream in = ex.getRequestBody()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (text.isBlank()) {
            return new LinkedHashMap<>();
        }
        Map<String, Object> m = Json.asMap(Json.parse(text));
        if (m == null) {
            throw new HttpError(400, "요청 본문은 JSON 객체여야 합니다");
        }
        return m;
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> out = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            String k = i < 0 ? kv : kv.substring(0, i);
            String v = i < 0 ? "" : kv.substring(i + 1);
            out.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return out;
    }

    private static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        byte[] bytes = Json.stringify(body).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    // --------------------------------------------------------------- static

    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8",
            "js", "text/javascript; charset=utf-8",
            "css", "text/css; charset=utf-8",
            "svg", "image/svg+xml");

    private void staticFile(HttpExchange ex, String path) throws IOException {
        if (!ex.getRequestMethod().equals("GET") && !ex.getRequestMethod().equals("HEAD")) {
            throw new HttpError(405, "허용하지 않는 메서드입니다");
        }
        String name = path.equals("/") ? "index.html" : path.substring(1);
        if (name.contains("..") || name.contains("/") || name.isEmpty()) {
            throw new HttpError(404, "없는 파일입니다");
        }
        try (InputStream in = WebServer.class.getResourceAsStream("/web/" + name)) {
            if (in == null) {
                throw new HttpError(404, "없는 파일입니다: " + name);
            }
            byte[] bytes = in.readAllBytes();
            String ext = name.substring(name.lastIndexOf('.') + 1);
            ex.getResponseHeaders().set("Content-Type", TYPES.getOrDefault(ext, "application/octet-stream"));
            ex.getResponseHeaders().set("Cache-Control", "no-cache");
            ex.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        }
    }
}
