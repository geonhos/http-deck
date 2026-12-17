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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fake API for the http-deck examples and integration tests. JDK only.
 * Run: java examples/FakeApi.java [port]   (default 8089)
 */
public final class FakeApi {
    public static final String PASSWORD = "S3CRET-deck-pw-7731";

    private final AtomicBoolean broken = new AtomicBoolean();
    private final Set<String> tokens = ConcurrentHashMap.newKeySet();

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8089;
        HttpServer server = start(port);
        System.out.println("FakeApi: http://127.0.0.1:" + server.getAddress().getPort() + "/");
    }

    /** Starts the fake API on 127.0.0.1; port 0 picks a free port. */
    public static HttpServer start(int port) throws IOException {
        FakeApi api = new FakeApi();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 0);
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-api");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", ex -> {
            try (ex) {
                api.handle(ex);
            } catch (RuntimeException e) {
                send(ex, 500, "application/json", "{\"error\":" + q(e.toString()) + "}");
            }
        });
        server.start();
        return server;
    }

    private void handle(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("X-Request-Id", UUID.randomUUID().toString());
        ex.getResponseHeaders().set("X-Api-Version", "v1");

        if (path.equals("/health")) {
            send(ex, broken.get() ? 503 : 200, "text/plain; charset=utf-8", broken.get() ? "broken" : "ok");
        } else if (path.equals("/auth/login") && method.equals("POST")) {
            String password = field(body, "password");
            if (!PASSWORD.equals(password)) {
                send(ex, 401, "application/json", "{\"error\":\"invalid credentials\"}");
                return;
            }
            String token = "tok-" + UUID.randomUUID();
            tokens.add(token);
            ex.getResponseHeaders().add("Set-Cookie", "session=" + token.substring(4, 12) + "; Path=/");
            // Echoes the password back so that masking of response bodies is exercised.
            json(ex, 200, "{\"token\":" + q(token) + ",\"email\":" + q(field(body, "email"))
                    + ",\"receivedPassword\":" + q(password) + "}");
        } else if (path.equals("/me")) {
            if (broken.get()) {
                json(ex, 500, "{\"error\":\"user service is broken\"}");
                return;
            }
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            if (auth == null || !auth.startsWith("Bearer ") || !tokens.contains(auth.substring(7))) {
                json(ex, 401, "{\"error\":\"unauthorized\"}");
                return;
            }
            json(ex, 200, "{\"id\":1,\"email\":\"qa@example.com\",\"name\":\"QA 테스터\",\"roles\":[\"qa\"]}");
        } else if (path.equals("/items") && method.equals("GET")) {
            if (broken.get()) {
                json(ex, 500, "{\"error\":\"items service is broken\"}");
                return;
            }
            json(ex, 200, "{\"items\":[{\"id\":10,\"name\":\"사과\",\"price\":1200},"
                    + "{\"id\":11,\"name\":\"바나나\",\"price\":800},{\"id\":12,\"name\":\"체리\",\"price\":3000}],\"total\":3}");
        } else if (path.equals("/items") && method.equals("POST")) {
            String name = field(body, "name");
            ex.getResponseHeaders().set("Location", "/items/13");
            json(ex, 201, "{\"id\":13,\"name\":" + q(name) + "}");
        } else if (path.startsWith("/items/")) {
            String id = path.substring(7);
            if (id.equals("10")) {
                json(ex, 200, "{\"id\":10,\"name\":\"사과\",\"price\":1200}");
            } else {
                json(ex, 404, "{\"error\":\"not found\"}");
            }
        } else if (path.equals("/slow")) {
            long ms = 500;
            String query = ex.getRequestURI().getQuery();
            if (query != null && query.startsWith("ms=")) {
                ms = Long.parseLong(query.substring(3));
            }
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            json(ex, 200, "{\"sleptMs\":" + ms + "}");
        } else if (path.equals("/big")) {
            int kb = Integer.parseInt(ex.getRequestURI().getQuery().substring(3));
            send(ex, 200, "text/plain; charset=utf-8", "x".repeat(kb * 1024));
        } else if (path.equals("/redirect")) {
            ex.getResponseHeaders().set("Location", "/items");
            send(ex, 302, "text/plain", "");
        } else if (path.equals("/cookie/set")) {
            ex.getResponseHeaders().add("Set-Cookie", "visited=yes; Path=/");
            json(ex, 200, "{\"set\":true}");
        } else if (path.equals("/cookie/check")) {
            String cookie = ex.getRequestHeaders().getFirst("Cookie");
            json(ex, 200, "{\"cookie\":" + q(cookie == null ? "" : cookie) + "}");
        } else if (path.equals("/echo")) {
            StringBuilder headers = new StringBuilder();
            Map<String, List<String>> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            sorted.putAll(ex.getRequestHeaders());
            for (Map.Entry<String, List<String>> e : sorted.entrySet()) {
                headers.append(headers.isEmpty() ? "" : ",").append(q(e.getKey().toLowerCase())).append(':').append(q(String.join(", ", e.getValue())));
            }
            String apiKey = ex.getRequestHeaders().getFirst("X-Api-Key");
            if (apiKey != null) {
                ex.getResponseHeaders().set("X-Echo-Key", apiKey);
            }
            String query = ex.getRequestURI().getRawQuery();
            json(ex, 200, "{\"method\":" + q(method) + ",\"path\":" + q(path) + ",\"query\":" + q(query == null ? "" : query)
                    + ",\"headers\":{" + headers + "},\"body\":" + q(body) + "}");
        } else if (path.equals("/admin/state")) {
            if (method.equals("POST")) {
                broken.set("true".equals(rawField(body, "broken")));
            }
            json(ex, 200, "{\"broken\":" + broken.get() + "}");
        } else {
            json(ex, 404, "{\"error\":\"not found\"}");
        }
    }

    private static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private static String rawField(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*(true|false)").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    private static void json(HttpExchange ex, int status, String body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", body);
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        }
    }

    private static String q(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c < 0x20 ? String.format("\\u%04x", (int) c) : String.valueOf(c));
            }
        }
        return sb.append('"').toString();
    }
}
