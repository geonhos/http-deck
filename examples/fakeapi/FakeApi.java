package fakeapi;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fake API for the examples and the integration tests. No external libraries.
 *
 * <pre>
 *   java examples/fakeapi/FakeApi.java [--port 18080] [--broken]
 * </pre>
 *
 * Switch state while running:
 * <pre>
 *   curl -X POST 'http://127.0.0.1:18080/__admin/mode?broken=true'   # 고장
 *   curl -X POST 'http://127.0.0.1:18080/__admin/mode?broken=false'  # 회복
 * </pre>
 */
public final class FakeApi {
    public static final String PASSWORD = "hunter2-SECRET-9f3a";
    public static final String API_KEY = "key-SECRET-77c1";

    private final HttpServer server;
    private final AtomicBoolean broken = new AtomicBoolean();
    private final Set<String> tokens = ConcurrentHashMap.newKeySet();
    private final AtomicInteger requestIds = new AtomicInteger();

    private FakeApi(int port, boolean broken) throws IOException {
        this.broken.set(broken);
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
    }

    public static FakeApi start(int port, boolean broken) throws IOException {
        FakeApi api = new FakeApi(port, broken);
        api.server.start();
        return api;
    }

    public int port() {
        return server.getAddress().getPort();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port();
    }

    public void setBroken(boolean b) {
        broken.set(b);
    }

    public void stop() {
        server.stop(0);
    }

    public static void main(String[] args) throws IOException {
        int port = 18080;
        boolean broken = false;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--port") && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            } else if (args[i].equals("--broken")) {
                broken = true;
            }
        }
        FakeApi api = start(port, broken);
        System.out.println("가짜 API: " + api.baseUrl() + " (상태: " + (broken ? "고장" : "회복") + ")");
        System.out.println("상태 바꾸기: POST " + api.baseUrl() + "/__admin/mode?broken=true|false");
    }

    // ------------------------------------------------------------------

    private void handle(HttpExchange ex) {
        try (ex) {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            String query = ex.getRequestURI().getRawQuery();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            switch (method + " " + path) {
                case "GET /health" -> text(ex, 200, "ok");
                case "GET /text" -> text(ex, 200, "hello ok world");
                case "POST /auth/login" -> {
                    if (body.contains("\"" + PASSWORD + "\"")) {
                        String token = "tok-" + UUID.randomUUID();
                        tokens.add(token);
                        json(ex, 200, "{\"token\":\"" + token + "\",\"user\":{\"email\":\"qa@example.com\"}}");
                    } else {
                        json(ex, 401, "{\"error\":\"invalid credentials\"}");
                    }
                }
                case "GET /me" -> {
                    if (!authorized(ex)) {
                        json(ex, 401, "{\"error\":\"unauthorized\"}");
                    } else {
                        json(ex, 200, "{\"id\":1,\"email\":\"qa@example.com\",\"name\":\"QA Tester\",\"roles\":[\"qa\",\"viewer\"]}");
                    }
                }
                case "GET /items" -> {
                    ex.getResponseHeaders().set("X-Request-Id", "req-" + requestIds.incrementAndGet());
                    ex.getResponseHeaders().set("X-Api-Version", "v1");
                    json(ex, 200, "{\"name\":\"catalog\",\"total\":3,\"items\":["
                            + "{\"id\":10,\"name\":\"apple\",\"price\":1200},"
                            + "{\"id\":11,\"name\":\"banana\",\"price\":800},"
                            + "{\"id\":12,\"name\":\"cherry\",\"price\":3000}]}");
                }
                case "GET /slow" -> {
                    long ms = 1000;
                    String v = param(query, "ms");
                    if (v != null) {
                        ms = Long.parseLong(v);
                    }
                    try {
                        Thread.sleep(ms);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    json(ex, 200, "{\"slept\":" + ms + "}");
                }
                case "GET /orders" -> {
                    if (!authorized(ex)) {
                        json(ex, 401, "{\"error\":\"unauthorized\"}");
                    } else if (broken.get()) {
                        json(ex, 500, "{\"error\":\"database unavailable\"}");
                    } else {
                        json(ex, 200, "{\"count\":1,\"orders\":[{\"id\":\"o-1\",\"amount\":5000}]}");
                    }
                }
                case "POST /orders" -> {
                    if (!authorized(ex) || !API_KEY.equals(ex.getRequestHeaders().getFirst("X-Api-Key"))) {
                        json(ex, 401, "{\"error\":\"unauthorized\"}");
                    } else if (broken.get()) {
                        json(ex, 503, "{\"error\":\"order service down\"}");
                    } else {
                        json(ex, 201, "{\"id\":\"o-2\",\"status\":\"created\"}");
                    }
                }
                case "POST /echo", "GET /echo", "PUT /echo" -> {
                    StringBuilder headers = new StringBuilder();
                    Map<String, List<String>> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                    sorted.putAll(ex.getRequestHeaders());
                    for (Map.Entry<String, List<String>> e : sorted.entrySet()) {
                        if (!headers.isEmpty()) {
                            headers.append(',');
                        }
                        headers.append(q(e.getKey().toLowerCase())).append(':').append(q(String.join(", ", e.getValue())));
                    }
                    json(ex, 200, "{\"method\":" + q(method) + ",\"path\":" + q(path) + ",\"query\":" + q(query == null ? "" : query)
                            + ",\"headers\":{" + headers + "},\"body\":" + q(body) + "}");
                }
                case "GET /redirect" -> {
                    ex.getResponseHeaders().set("Location", "/items");
                    ex.sendResponseHeaders(302, -1);
                }
                case "GET /cookie/set" -> {
                    ex.getResponseHeaders().add("Set-Cookie", "session=abc123; Path=/");
                    json(ex, 200, "{\"ok\":true}");
                }
                case "GET /cookie/check" -> {
                    String cookie = ex.getRequestHeaders().getFirst("Cookie");
                    if (cookie != null && cookie.contains("session=abc123")) {
                        json(ex, 200, "{\"session\":\"abc123\"}");
                    } else {
                        json(ex, 401, "{\"error\":\"no session\"}");
                    }
                }
                case "POST /__admin/mode" -> {
                    broken.set("true".equals(param(query, "broken")));
                    json(ex, 200, "{\"broken\":" + broken.get() + "}");
                }
                case "GET /__admin/mode" -> json(ex, 200, "{\"broken\":" + broken.get() + "}");
                default -> json(ex, 404, "{\"error\":\"not found\"}");
            }
        } catch (IOException | RuntimeException e) {
            // ignore broken connections
        }
    }

    private boolean authorized(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        return auth != null && auth.startsWith("Bearer ") && tokens.contains(auth.substring(7).trim());
    }

    private static String param(String query, String name) {
        if (query == null) {
            return null;
        }
        for (String kv : query.split("&")) {
            if (kv.startsWith(name + "=")) {
                return kv.substring(name.length() + 1);
            }
        }
        return null;
    }

    private static void json(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", body);
    }

    private static void text(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, "text/plain; charset=utf-8", body);
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
