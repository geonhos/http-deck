import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** http-deck 검증 키트용 가짜 API. 실행: java FakeApi.java [port] (기본 18080) */
public class FakeApi {
    static final String USER = "kit-user";
    static final String PASSWORD = "KITSECRET-PW-7f3a9c";
    static volatile boolean broken = true; // 시작 상태는 "고장"
    static final Set<String> tokens = ConcurrentHashMap.newKeySet();

    static final String CATALOG = "{\"items\":["
        + "{\"id\":10,\"name\":\"alpha\",\"active\":true,\"price\":2.5,\"note\":null},"
        + "{\"id\":11,\"name\":\"beta\",\"active\":false,\"price\":10,\"note\":null},"
        + "{\"id\":12,\"name\":\"gamma\",\"active\":true,\"price\":7.25,\"note\":null}],"
        + "\"total\":3,\"name\":\"kit\"}";
    static final String CATALOG_BROKEN = "{\"items\":["
        + "{\"id\":99,\"name\":\"alpha\",\"active\":true,\"price\":2.5,\"note\":null},"
        + "{\"id\":11,\"name\":\"beta\",\"active\":false,\"price\":10,\"note\":null}],"
        + "\"total\":2,\"name\":\"kit\"}";

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 18080;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/", FakeApi::handle);
        server.start();
        System.out.println("FakeApi listening on http://127.0.0.1:" + port + " (state=" + mode() + ")");
    }

    static String mode() { return broken ? "broken" : "recovered"; }

    static void handle(HttpExchange ex) throws IOException {
        try {
            route(ex);
        } catch (Exception e) {
            send(ex, 500, "{\"error\":" + q(String.valueOf(e)) + "}");
        } finally {
            ex.close();
        }
    }

    static void route(HttpExchange ex) throws Exception {
        String method = ex.getRequestMethod();
        String path = ex.getRequestURI().getPath();
        String query = ex.getRequestURI().getRawQuery();
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        if (path.equals("/admin/state")) {
            if (method.equals("POST")) {
                String m = param(query, "mode");
                if ("broken".equals(m)) broken = true;
                else if ("recovered".equals(m)) broken = false;
                else { send(ex, 400, "{\"error\":\"mode must be broken or recovered\"}"); return; }
            }
            send(ex, 200, "{\"mode\":\"" + mode() + "\"}");
        } else if (path.equals("/health")) {
            send(ex, 200, "{\"status\":\"ok\"}");
        } else if (path.equals("/auth/login") && method.equals("POST")) {
            boolean ok = USER.equals(field(body, "username")) && PASSWORD.equals(field(body, "password"));
            if (!ok) { send(ex, 401, "{\"error\":\"invalid credentials\"}"); return; }
            String token = "tok-" + UUID.randomUUID();
            tokens.add(token);
            send(ex, 200, "{\"token\":" + q(token) + ",\"expiresIn\":3600,\"user\":{\"name\":\"" + USER + "\"}}");
        } else if (path.equals("/me")) {
            if (!authorized(ex)) return;
            if (broken) send(ex, 500, "{\"error\":\"session store down\"}");
            else send(ex, 200, "{\"name\":\"" + USER + "\",\"role\":\"member\"}");
        } else if (path.equals("/orders")) {
            if (!authorized(ex)) return;
            if (broken) send(ex, 200, "{\"orders\":[],\"count\":0}");
            else send(ex, 200, "{\"orders\":[{\"id\":1},{\"id\":2}],\"count\":2}");
        } else if (path.equals("/items")) {
            send(ex, 200, broken ? CATALOG_BROKEN : CATALOG);
        } else if (path.equals("/catalog")) { // 상태와 무관하게 항상 같은 본문
            send(ex, 200, CATALOG);
        } else if (path.equals("/list")) { // 최상위 JSON 배열
            send(ex, 200, "[{\"id\":1,\"name\":\"one\"},{\"id\":2,\"name\":\"two\"},{\"id\":3,\"name\":\"three\"}]");
        } else if (path.equals("/slow")) {
            String ms = param(query, "ms");
            long delay = ms == null ? 1000 : Long.parseLong(ms);
            Thread.sleep(delay);
            send(ex, 200, "{\"slept\":" + delay + "}");
        } else if (path.equals("/redirect")) {
            ex.getResponseHeaders().add("Location", "/health");
            send(ex, 302, "{\"redirect\":\"/health\"}");
        } else if (path.startsWith("/status/")) {
            int code = Integer.parseInt(path.substring("/status/".length()));
            send(ex, code, "{\"status\":" + code + "}");
        } else if (path.equals("/echo")) {
            StringBuilder h = new StringBuilder();
            for (Map.Entry<String, java.util.List<String>> e : ex.getRequestHeaders().entrySet()) {
                if (h.length() > 0) h.append(',');
                h.append(q(e.getKey().toLowerCase())).append(':').append(q(String.join(",", e.getValue())));
            }
            send(ex, 200, "{\"method\":" + q(method) + ",\"path\":" + q(path) + ",\"query\":" + q(query == null ? "" : query)
                + ",\"headers\":{" + h + "},\"body\":" + q(body) + "}");
        } else {
            send(ex, 404, "{\"error\":\"not found\"}");
        }
    }

    static boolean authorized(HttpExchange ex) throws IOException {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.startsWith("Bearer ") && tokens.contains(auth.substring(7).trim())) return true;
        send(ex, 401, "{\"error\":\"unauthorized\"}");
        return false;
    }

    static void send(HttpExchange ex, int code, String json) throws IOException {
        byte[] b = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("X-Request-Id", UUID.randomUUID().toString());
        ex.getResponseHeaders().set("X-Kit-Version", "1");
        ex.sendResponseHeaders(code, b.length);
        ex.getResponseBody().write(b);
    }

    static String param(String query, String name) {
        if (query == null) return null;
        for (String kv : query.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0 && kv.substring(0, i).equals(name)) return kv.substring(i + 1);
        }
        return null;
    }

    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + name + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1) : null;
    }

    static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        return sb.append('"').toString();
    }
}
