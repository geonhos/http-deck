import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * http-deck 예제와 통합 테스트용 가짜 API. JDK만 씁니다.
 *
 * 실행: java examples/FakeApi.java [포트=8089] [broken]
 *
 * 상태 전환: POST /admin/broken 은 "고장", POST /admin/healthy 는 "회복" 상태로 바꿉니다.
 * 고장 상태에서는 GET /me 가 500, GET /items 가 항목 2개만 돌려줍니다.
 */
public final class FakeApi {
    public static final String EMAIL = "qa@example.com";
    public static final String PASSWORD = "Sup3r-Secret-Pw-9137";
    public static final String API_KEY = "key-SECRET-5521-abcd";

    private final HttpServer server;
    private final AtomicBoolean broken = new AtomicBoolean();
    private final Set<String> tokens = ConcurrentHashMap.newKeySet();
    private final AtomicInteger logins = new AtomicInteger();

    private FakeApi(HttpServer server) { this.server = server; }

    public static FakeApi start(int port) throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        FakeApi api = new FakeApi(s);
        s.createContext("/", api::handle);
        s.setExecutor(Executors.newCachedThreadPool());
        s.start();
        return api;
    }

    public int port() { return server.getAddress().getPort(); }

    public void stop() { server.stop(0); }

    public void setBroken(boolean b) { broken.set(b); }

    public int logins() { return logins.get(); }

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8089;
        FakeApi api = start(port);
        if (args.length > 1 && args[1].equals("broken")) api.setBroken(true);
        System.out.println("가짜 API: http://127.0.0.1:" + api.port() + (api.broken.get() ? " (고장 상태)" : " (회복 상태)"));
        System.out.println("상태 전환: curl -X POST http://127.0.0.1:" + api.port() + "/admin/broken | /admin/healthy");
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            URI uri = ex.getRequestURI();
            String path = uri.getPath();
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("X-Request-Id", UUID.randomUUID().toString());
            switch (method + " " + path) {
                case "GET /health" -> send(ex, 200, "text/plain; charset=utf-8", "ok");
                case "POST /admin/broken" -> { broken.set(true); json(ex, 200, "{\"mode\":\"broken\"}"); }
                case "POST /admin/healthy" -> { broken.set(false); json(ex, 200, "{\"mode\":\"healthy\"}"); }
                case "GET /admin/mode" -> json(ex, 200, "{\"mode\":\"" + (broken.get() ? "broken" : "healthy") + "\"}");
                case "POST /auth/login" -> {
                    if (body.contains("\"" + EMAIL + "\"") && body.contains("\"" + PASSWORD + "\"")) {
                        String token = "tok-" + UUID.randomUUID();
                        tokens.add(token);
                        logins.incrementAndGet();
                        ex.getResponseHeaders().add("Set-Cookie", "session=sess-" + logins.get() + "; Path=/");
                        json(ex, 200, "{\"token\":\"" + token + "\",\"user\":{\"email\":\"" + EMAIL + "\"}}");
                    } else {
                        json(ex, 401, "{\"error\":\"invalid credentials\"}");
                    }
                }
                case "GET /me" -> {
                    if (!authorized(ex)) { json(ex, 401, "{\"error\":\"unauthorized\"}"); return; }
                    if (broken.get()) { json(ex, 500, "{\"error\":\"internal error\"}"); return; }
                    json(ex, 200, "{\"id\":1,\"name\":\"QA 김\",\"email\":\"" + EMAIL + "\",\"roles\":[\"qa\",\"viewer\"],\"active\":true}");
                }
                case "GET /items" -> {
                    String items = "{\"id\":10,\"name\":\"사과\",\"price\":1200},{\"id\":11,\"name\":\"배\",\"price\":2500.5}"
                            + (broken.get() ? "" : ",{\"id\":12,\"name\":\"감\",\"price\":800}");
                    json(ex, 200, "{\"items\":[" + items + "],\"total\":" + (broken.get() ? 2 : 3) + "}");
                }
                case "POST /items" -> json(ex, 201, "{\"id\":13,\"created\":true,\"received\":" + (body.isBlank() ? "null" : body) + "}");
                case "GET /slow" -> {
                    long ms = 2000;
                    String q = uri.getQuery();
                    if (q != null && q.startsWith("ms=")) ms = Long.parseLong(q.substring(3));
                    try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    json(ex, 200, "{\"slept\":" + ms + "}");
                }
                case "GET /redirect" -> {
                    ex.getResponseHeaders().add("Location", "/health");
                    send(ex, 302, "text/plain", "moved");
                }
                case "GET /cookie" -> {
                    String c = ex.getRequestHeaders().getFirst("Cookie");
                    json(ex, 200, "{\"cookie\":" + (c == null ? "null" : "\"" + c + "\"") + "}");
                }
                case "POST /echo" -> {
                    StringBuilder hs = new StringBuilder();
                    for (Map.Entry<String, List<String>> e : ex.getRequestHeaders().entrySet()) {
                        if (!hs.isEmpty()) hs.append(',');
                        hs.append('"').append(esc(e.getKey())).append("\":\"").append(esc(String.join(", ", e.getValue()))).append('"');
                    }
                    json(ex, 200, "{\"headers\":{" + hs + "},\"body\":\"" + esc(body) + "\"}");
                }
                case "GET /big" -> send(ex, 200, "text/plain", "x".repeat(300 * 1024));
                default -> json(ex, 404, "{\"error\":\"not found\",\"path\":\"" + esc(path) + "\"}");
            }
        }
    }

    private boolean authorized(HttpExchange ex) {
        String a = ex.getRequestHeaders().getFirst("Authorization");
        return a != null && a.startsWith("Bearer ") && tokens.contains(a.substring(7));
    }

    private static String esc(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static void json(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", body);
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
        if (b.length > 0) {
            try (OutputStream os = ex.getResponseBody()) { os.write(b); }
        }
    }
}
