package httpdeck.run;

import static httpdeck.testing.Assert.*;

import com.sun.net.httpserver.HttpServer;
import httpdeck.env.Environments;
import httpdeck.env.Masker;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.store.Report;
import httpdeck.testing.Test;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** 응답이 비밀값을 여러 형태로 되돌려 줄 때 실행 기록·리포트에 평문이 남지 않는지 확인합니다. */
public class SecretLeakTest {
    /** 경로마다 정해진 본문을 돌려주는 작은 서버. */
    static HttpServer serve(Map<String, String> bodies) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        s.createContext("/", ex -> {
            try (ex) {
                String b = bodies.getOrDefault(ex.getRequestURI().getPath(), "{}");
                byte[] bytes = b.getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().set("Content-Type", "application/json");
                ex.sendResponseHeaders(200, bytes.length);
                ex.getResponseBody().write(bytes);
            }
        });
        s.start();
        return s;
    }

    static Path dir(String base, Map<String, String> secrets, String http) throws Exception {
        Path d = Files.createTempDirectory("hdleak");
        Files.writeString(d.resolve("http-client.env.json"), "{\"dev\":{\"base\":\"" + base + "\"}}");
        Files.writeString(d.resolve("http-client.private.env.json"), Json.write(Map.of("dev", secrets)));
        Files.writeString(d.resolve("a.http"), http);
        return d;
    }

    static RunState run(Path d) {
        Runner r = new Runner(Workspace.load(d), Environments.load(d), Duration.ofSeconds(5));
        RunState s = new RunState("dev", "test", r.idsForTags(List.of()));
        r.execute(s, null);
        return s;
    }

    static final String SLASH = "abc/def/ghi-42";
    static final String KOREAN = "비밀번호-secret-42";
    static final String HTMLISH = "a<b>c&d-secret";

    @Test
    public void maskerCoversJsonEscapeStyles() {
        Masker m = new Masker(List.of(SLASH, KOREAN, HTMLISH));
        eq("x *** y", m.mask("x abc\\/def\\/ghi-42 y"));
        eq("x *** y", m.mask("x \\ube44\\ubc00\\ubc88\\ud638-secret-42 y"));
        eq("x *** y", m.mask("x \\uBE44\\uBC00\\uBC88\\uD638-secret-42 y"));
        eq("x *** y", m.mask("x a\\u003cb\\u003ec\\u0026d-secret y"));
    }

    @Test
    public void escapedEchoesAreMaskedInRunAndReport() throws Exception {
        String escaped = "{\"a\":\"abc\\/def\\/ghi-42\",\"b\":\"\\ube44\\ubc00\\ubc88\\ud638-secret-42\",\"c\":\"a\\u003cb\\u003ec\\u0026d-secret\"}";
        HttpServer srv = serve(Map.of("/e", escaped));
        try {
            String base = "http://127.0.0.1:" + srv.getAddress().getPort();
            Path d = dir(base, Map.of("s1", SLASH, "s2", KOREAN, "s3", HTMLISH), "GET {{base}}/e\n");
            RunState s = run(d);
            Map<String, Object> json = s.toJson();
            String stored = Json.write(json);
            notContains(stored, "ghi-42");
            notContains(stored, "secret-42");
            notContains(stored, "d-secret");
            // UI 와 리포트는 본문을 JSON 으로 다시 풀어 보여 줍니다. 풀어도 평문이 없어야 합니다.
            @SuppressWarnings("unchecked")
            Map<String, Object> resp = (Map<String, Object>) ((Map<String, Object>) ((List<?>) json.get("results")).get(0)).get("response");
            String decoded = Json.write(Json.parse(String.valueOf(resp.get("body"))));
            for (String secret : List.of(SLASH, KOREAN, HTMLISH)) notContains(decoded, secret);
            String html = Report.html(json, Map.of(), Environments.load(d).masker());
            for (String secret : List.of(SLASH, KOREAN, HTMLISH, Report.esc(HTMLISH))) notContains(html, secret);
        } finally {
            srv.stop(0);
        }
    }

    @Test
    public void reportMasksBodiesDecodedForDisplay() {
        // 이전 버전이 남긴 기록처럼 본문에 이스케이프된 비밀값이 있어도 리포트에는 남지 않아야 합니다.
        Map<String, Object> resp = Map.of("status", 200, "headers", List.of(), "truncated", false,
                "body", "{\"c\":\"a\\u003cb\\u003ec\\u0026d-secret\"}");
        Map<String, Object> r = new java.util.LinkedHashMap<>(Map.of("index", 0, "requestId", "a.http#1", "name", "n",
                "file", "a.http", "line", 1, "status", "pass", "timeMs", 1, "response", resp));
        Map<String, Object> run = Map.of("id", "x", "scope", "s", "startedAt", "2026-01-01T00:00Z", "durationMs", 1L, "status", "done",
                "counts", Map.of("pass", 1, "fail", 0, "error", 0, "skipped", 0), "results", List.of(r));
        String html = Report.html(run, Map.of(), new Masker(List.of(HTMLISH)));
        notContains(html, "d-secret");
    }

    @Test
    public void truncatedTextDoesNotLeakSecretPrefix() throws Exception {
        String secret = "LONGSECRET-0123456789";
        String abbrevBody = "x".repeat(190) + secret;
        String bigBody = "y".repeat(Runner.MAX_BODY - 5) + secret;
        HttpServer srv = serve(Map.of("/a", abbrevBody, "/big", bigBody));
        try {
            String base = "http://127.0.0.1:" + srv.getAddress().getPort();
            Path d = dir(base, Map.of("s", secret), """
                    ### a
                    # @expect body contains "nope"
                    GET {{base}}/a

                    ### big
                    GET {{base}}/big
                    """);
            String stored = Json.write(run(d).toJson());
            notContains(stored, "LONGSEC");
            notContains(stored, "LONGS");
        } finally {
            srv.stop(0);
        }
    }

    @Test
    public void deepJsonResponseIsOneResultNotACrash() throws Exception {
        HttpServer srv = serve(Map.of("/deep", "[".repeat(200_000), "/ok", "{}"));
        try {
            String base = "http://127.0.0.1:" + srv.getAddress().getPort();
            Path d = dir(base, Map.of(), """
                    ### deep
                    # @expect json $ exists
                    # @capture v = $.x
                    GET {{base}}/deep

                    ### ok
                    GET {{base}}/ok
                    """);
            Map<String, Object> json = run(d).toJson();
            List<?> results = (List<?>) json.get("results");
            eq(2, results.size());
            eq("fail", ((Map<?, ?>) results.get(0)).get("status"));
            eq("pass", ((Map<?, ?>) results.get(1)).get("status"));
        } finally {
            srv.stop(0);
        }
    }
}
