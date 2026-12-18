package httpdeck.web;

import static httpdeck.testing.Assert.*;

import httpdeck.json.Json;
import httpdeck.testing.Examples;
import httpdeck.testing.Fake;
import httpdeck.testing.Test;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public class WebServerTest {
    final HttpClient http = HttpClient.newHttpClient();
    String base;

    HttpResponse<String> call(String method, String path, String body) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path));
        b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> json(String method, String path, String body) throws Exception {
        HttpResponse<String> r = call(method, path, body);
        isTrue(r.statusCode() == 200, method + " " + path + " -> " + r.statusCode() + " " + r.body());
        return (Map<String, Object>) Json.parse(r.body());
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> waitRun(String id) throws Exception {
        for (int i = 0; i < 200; i++) {
            Map<String, Object> run = json("GET", "/api/runs/" + id, null);
            if (!"running".equals(run.get("status"))) return run;
            Thread.sleep(100);
        }
        throw new AssertionError("run did not finish");
    }

    static String enc(String s) { return URLEncoder.encode(s, StandardCharsets.UTF_8); }

    @Test
    @SuppressWarnings("unchecked")
    public void apiFlow() throws Exception {
        try (Fake api = Fake.start()) {
            Path dir = Examples.copy(api);
            WebServer ws = new WebServer(dir, Duration.ofSeconds(10), "dev");
            base = "http://127.0.0.1:" + ws.start(0);
            try {
                String index = call("GET", "/", null).body();
                contains(index, "http-deck");
                notContains(index, "https://");
                isTrue(call("GET", "/app.js", null).statusCode() == 200, "app.js");
                isTrue(call("GET", "/../etc/passwd", null).statusCode() == 404, "traversal");

                Map<String, Object> envs = json("GET", "/api/envs", null);
                eq(List.of("dev", "staging"), envs.get("envs"));
                eq("dev", envs.get("default"));
                notContains(Json.write(envs), Fake.constant("PASSWORD"));

                Map<String, Object> tree = json("GET", "/api/tree?env=dev", null);
                eq(List.of("auth", "catalog", "slow", "smoke"), tree.get("tags"));
                isTrue(((List<?>) tree.get("errors")).size() == 2, "two parse errors: " + tree.get("errors"));

                Map<String, Object> login = json("GET", "/api/requests/" + enc("auth/login.http#1") + "?env=dev", null);
                String preview = Json.write(login.get("preview"));
                notContains(preview, Fake.constant("PASSWORD"));
                contains(preview, "***");
                Map<String, Object> me = json("GET", "/api/requests/" + enc("auth/login.http#2") + "?env=dev", null);
                eq(List.of("token"), me.get("pendingCaptures"));
                Map<String, Object> mv = json("GET", "/api/requests/" + enc("missing-var.http#1") + "?env=dev", null);
                eq(List.of("ownerId", "traceId"), mv.get("missing"));

                // 고장 상태로 전체 실행 → 실패 → 회복 → 실패만 다시 실행
                api.setBroken(true);
                List<String> ids = List.of("auth/login.http#1", "auth/login.http#2", "catalog/items.http#1", "catalog/items.http#4");
                Map<String, Object> started = json("POST", "/api/runs", Json.write(Map.of("env", "dev", "selection", ids, "scope", "태그: smoke")));
                Map<String, Object> run = waitRun((String) started.get("runId"));
                eq(Map.of("pass", 2L, "fail", 2L, "error", 0L, "skipped", 0L), run.get("counts"));
                String runId = (String) run.get("id");

                json("PUT", "/api/runs/" + runId + "/results/1/note", "{\"note\":\"서버 500, 이슈 등록함\"}");
                contains(Examples.readAll(dir.resolve(".httpdeck/runs")), "서버 500, 이슈 등록함");

                api.setBroken(false);
                Map<String, Object> rerun = json("POST", "/api/runs/" + runId + "/rerun-failed", null);
                eq(List.of("auth/login.http#1", "auth/login.http#2", "catalog/items.http#1"), rerun.get("ids"));
                Map<String, Object> second = waitRun((String) rerun.get("runId"));
                eq(3L, ((Map<?, ?>) second.get("counts")).get("pass"));
                eq(Map.of("auth/login.http#2", "recovered", "catalog/items.http#1", "recovered"), second.get("compare"));

                // 다시 고장 → 새 실패
                api.setBroken(true);
                Map<String, Object> third = waitRun((String) json("POST", "/api/runs", Json.write(Map.of("env", "dev", "selection", ids))).get("runId"));
                eq(Map.of("auth/login.http#2", "new-fail", "catalog/items.http#1", "new-fail"), third.get("compare"));

                Map<String, Object> list = json("GET", "/api/runs", null);
                eq(3, ((List<?>) list.get("runs")).size());

                HttpResponse<String> rep = call("GET", "/api/runs/" + runId + "/report", null);
                eq(200, rep.statusCode());
                contains(rep.headers().firstValue("Content-Disposition").orElse(""), "attachment");
                contains(rep.body(), "서버 500, 이슈 등록함");
                notContains(rep.body(), Fake.constant("PASSWORD"));
                notContains(rep.body(), "<script");
                notContains(rep.body(), "<link");

                // 중지
                api.setBroken(false);
                Map<String, Object> slow = json("POST", "/api/runs", Json.write(Map.of("env", "dev",
                        "selection", List.of("misc/misc.http#5", "broken.http#1", "missing-var.http#1"))));
                String sid = (String) slow.get("runId");
                Thread.sleep(300);
                Map<String, Object> mid = json("GET", "/api/runs/" + sid, null);
                eq("running", mid.get("status"));
                eq("느린 요청", mid.get("current"));
                isTrue(call("POST", "/api/runs", Json.write(Map.of("env", "dev", "selection", ids))).statusCode() == 409, "one run at a time");
                json("POST", "/api/runs/" + sid + "/stop", null);
                Map<String, Object> stopped = waitRun(sid);
                eq("stopped", stopped.get("status"));
                // 중지는 지금 기다리는 요청도 취소하므로 느린 요청까지 3개 모두 skipped 입니다.
                eq(3L, ((Map<?, ?>) stopped.get("counts")).get("skipped"));

                String all = Examples.readAll(dir.resolve(".httpdeck/runs"));
                notContains(all, Fake.constant("PASSWORD"));
                notContains(all, Fake.constant("API_KEY"));

                // 다시 읽기
                Files.writeString(dir.resolve("new.http"), "GET {{baseUrl}}/health\n");
                Map<String, Object> reloaded = json("POST", "/api/reload?env=dev", null);
                contains(Json.write(reloaded.get("tree")), "new.http#1");
            } finally {
                ws.stop();
            }
        }
    }

    @Test
    public void emptyFolderAndNoEnv() throws Exception {
        Path dir = Files.createTempDirectory("hdempty");
        WebServer ws = new WebServer(dir, Duration.ofSeconds(5), null);
        base = "http://127.0.0.1:" + ws.start(0);
        try {
            Map<String, Object> tree = json("GET", "/api/tree", null);
            eq(0L, tree.get("count"));
            eq(dir.toAbsolutePath().normalize().toString(), tree.get("root"));
            Map<String, Object> envs = json("GET", "/api/envs", null);
            eq(List.of(), envs.get("envs"));
            eq(false, envs.get("hasFiles"));
            eq(400, call("POST", "/api/runs", "{\"selection\":[]}").statusCode());
            eq(404, call("GET", "/api/runs/abc123", null).statusCode());
        } finally {
            ws.stop();
        }
    }

    @Test
    public void rejectsForeignHostAndCrossOriginWrites() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-origin");
        Files.writeString(dir.resolve("a.http"), "GET http://127.0.0.1:1/x\n");
        WebServer ws = new WebServer(dir, Duration.ofSeconds(2), null);
        int port = ws.start(0);
        base = "http://127.0.0.1:" + port;
        try {
            // DNS 리바인딩: Host 가 다른 이름이면 거절
            eq(403, raw(port, "GET /api/runs HTTP/1.1\r\nHost: evil.example:" + port + "\r\nConnection: close\r\n\r\n"));
            // 다른 사이트에서 온 POST (CORS 단순 요청) 는 거절
            String body = "{\"selection\":[\"a.http#1\"]}";
            eq(403, raw(port, "POST /api/runs HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nOrigin: https://evil.example\r\n"
                    + "Content-Type: text/plain\r\nContent-Length: " + body.length() + "\r\nConnection: close\r\n\r\n" + body));
            eq(0, ((List<?>) json("GET", "/api/runs", null).get("runs")).size());
            // 같은 출처와 localhost 는 허용
            eq(200, raw(port, "GET /api/envs HTTP/1.1\r\nHost: localhost:" + port + "\r\nConnection: close\r\n\r\n"));
            eq(200, raw(port, "POST /api/reload HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\nOrigin: http://127.0.0.1:" + port
                    + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"));
        } finally {
            ws.stop();
        }
    }

    /** Host 와 Origin 을 마음대로 넣기 위해 소켓으로 보내고 상태 코드만 돌려줍니다. */
    static int raw(int port, String request) throws Exception {
        try (java.net.Socket s = new java.net.Socket("127.0.0.1", port)) {
            s.getOutputStream().write(request.getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().flush();
            String status = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8)).readLine();
            return Integer.parseInt(status.split(" ")[1]);
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void concurrentLaunchesStartOnlyOneRun() throws Exception {
        try (Fake api = Fake.start()) {
            Path dir = Files.createTempDirectory("httpdeck-race");
            Files.writeString(dir.resolve("a.http"), "# @expect status 500\nGET " + api.base() + "/slow?ms=300\n");
            WebServer ws = new WebServer(dir, Duration.ofSeconds(10), null);
            base = "http://127.0.0.1:" + ws.start(0);
            try {
                String first = (String) json("POST", "/api/runs", "{\"selection\":[\"a.http#1\"]}").get("runId");
                eq("fail", ((Map<String, Object>) ((List<Object>) waitRun(first).get("results")).get(0)).get("status"));
                // "실패만 다시 실행" 과 새 실행을 동시에 여러 번 보내도 실행은 하나만 시작해야 합니다.
                int n = 12;
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(n);
                java.util.concurrent.CountDownLatch go = new java.util.concurrent.CountDownLatch(1);
                List<java.util.concurrent.Future<Integer>> fs = new java.util.ArrayList<>();
                for (int i = 0; i < n; i++) {
                    boolean rerun = i % 2 == 0;
                    fs.add(pool.submit(() -> {
                        go.await();
                        return rerun ? call("POST", "/api/runs/" + first + "/rerun-failed", null).statusCode()
                                : call("POST", "/api/runs", "{\"selection\":[\"a.http#1\"]}").statusCode();
                    }));
                }
                go.countDown();
                int ok = 0;
                for (var f : fs) if (f.get() == 200) ok++;
                pool.shutdown();
                eq(1, ok, "동시에 시작된 실행 수");
            } finally {
                ws.stop();
            }
        }
    }

    @Test
    public void localHostCheck() {
        isTrue(WebServer.isLocal("127.0.0.1:7878", "", 7878), "ip");
        isTrue(WebServer.isLocal("localhost:7878", "", 7878), "localhost");
        isTrue(WebServer.isLocal("[::1]:7878", "", 7878), "ipv6");
        isTrue(WebServer.isLocal("http://127.0.0.1:7878", "http://", 7878), "origin");
        isFalse(WebServer.isLocal("127.0.0.1:7879", "", 7878), "other port");
        isFalse(WebServer.isLocal("127.0.0.1", "", 7878), "no port on non-default port");
        isTrue(WebServer.isLocal("127.0.0.1", "", 80), "default port omitted");
        isTrue(WebServer.isLocal("http://localhost", "http://", 80), "origin default port");
        isFalse(WebServer.isLocal("127.0.0.1.evil.example:7878", "", 7878), "suffix");
        isFalse(WebServer.isLocal("https://127.0.0.1:7878", "http://", 7878), "scheme");
    }

    @Test
    public void badNoteRequestsAreClientErrors() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-note");
        Files.writeString(dir.resolve("a.http"), "GET http://127.0.0.1:1/x\n");
        WebServer ws = new WebServer(dir, Duration.ofSeconds(2), null);
        base = "http://127.0.0.1:" + ws.start(0);
        try {
            String id = (String) json("POST", "/api/runs", "{\"selection\":[\"a.http#1\"]}").get("runId");
            waitRun(id);
            json("PUT", "/api/runs/" + id + "/results/0/note", "{\"note\":\"keep\"}");
            eq(400, call("PUT", "/api/runs/" + id + "/results/0/note", "\"str\"").statusCode());
            eq(400, call("PUT", "/api/runs/" + id + "/results/0/note", "{\"note\":5}").statusCode());
            eq(404, call("PUT", "/api/runs/" + id + "/results/99999999999/note", "{\"note\":\"x\"}").statusCode());
            eq(400, call("POST", "/api/runs", "[".repeat(200_000)).statusCode());
            @SuppressWarnings("unchecked")
            Map<String, Object> r0 = (Map<String, Object>) ((List<?>) json("GET", "/api/runs/" + id, null).get("results")).get(0);
            eq("keep", r0.get("note"));
        } finally {
            ws.stop();
        }
    }

    /**
     * JS 실행 환경이 없어(Node 사용 불가, JDK 에 JS 엔진 없음) 동작 대신 소스를 확인하는 회귀 방지 검사입니다.
     * 실행 중 트리를 다시 그릴 때 포커스가 트리에 있었으면 focusRow 로 되돌려야 합니다.
     */
    @Test
    public void treeRerenderKeepsKeyboardFocus() throws Exception {
        String js = new String(WebServer.class.getResourceAsStream("/web/app.js").readAllBytes(), StandardCharsets.UTF_8);
        int start = js.indexOf("function renderTree()");
        String body = js.substring(start, js.indexOf("\n}\n", start));
        isTrue(body.indexOf("box.contains(document.activeElement)") < body.indexOf("box.innerHTML = '';\n  box.appendChild(frag);"), "focus captured before rebuild");
        contains(body, "if (hadFocus) focusRow(false);");
    }
}
