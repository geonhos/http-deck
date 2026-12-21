package httpdeck.web;

import com.sun.net.httpserver.HttpServer;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.run.Runner;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;
import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Stream;

import static httpdeck.testing.Assert.assertContains;
import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertNotContains;
import static httpdeck.testing.Assert.assertTrue;

/** Drives the web API in-process against the fake API and a copy of examples/. */
@SuppressWarnings("unchecked")
public class WebApiIntegrationTest {
    private static final List<String> SMOKE = List.of("items/items.http#1", "auth/login.http#2", "auth/login.http#1");

    private HttpServer api;
    private WebServer server;
    private Path dir;
    private final List<String> bodies = new ArrayList<>();

    private void start() throws Exception {
        api = TestSupport.startFakeApi();
        dir = TestSupport.copyExamples(api.getAddress().getPort());
        server = new WebServer(dir, 0, "dev", Duration.ofSeconds(10));
        server.start();
    }

    private void stop() {
        server.stop();
        api.stop(0);
    }

    private HttpResponse<String> call(String method, String path, Object body) throws Exception {
        HttpResponse<String> r = TestSupport.http(method, server.url() + path.substring(1), body == null ? null : Json.write(body));
        bodies.add(r.body());
        return r;
    }

    private Map<String, Object> json(String method, String path, Object body, int status) throws Exception {
        HttpResponse<String> r = call(method, path, body);
        assertEquals(status, r.statusCode(), method + " " + path + " -> " + r.body());
        assertContains(r.headers().firstValue("Content-Type").orElse(""), "application/json");
        return (Map<String, Object>) Json.parse(r.body());
    }

    private static String enc(String id) {
        return URLEncoder.encode(id, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private Map<String, Object> waitDone(String runId) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline) {
            Map<String, Object> run = json("GET", "/api/runs/" + runId, null, 200);
            if (!run.get("state").equals("running")) {
                return run;
            }
            Thread.sleep(50);
        }
        throw new AssertionError("run did not finish: " + runId);
    }

    private String startRun(List<String> ids, String scope) throws Exception {
        return (String) json("POST", "/api/runs", Json.obj("env", "dev", "ids", ids, "scope", scope), 200).get("runId");
    }

    private static Map<String, String> statusById(Map<String, Object> run) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        for (Object o : (List<Object>) run.get("results")) {
            Map<String, Object> r = (Map<String, Object>) o;
            m.put((String) r.get("requestId"), (String) r.get("status"));
        }
        return m;
    }

    @Test
    public void treeEnvsAndRequestPreview() throws Exception {
        start();
        try {
            Map<String, Object> tree = json("GET", "/api/tree", null, 200);
            assertEquals(dir.toAbsolutePath().normalize().toString(), tree.get("root"));
            assertEquals(false, tree.get("empty"));
            assertTrue(((List<Object>) tree.get("tags")).containsAll(List.of("smoke", "auth", "checks")), "tags");
            Map<String, Object> err = (Map<String, Object>) ((List<Object>) tree.get("parseErrors")).get(0);
            assertEquals("broken.http", err.get("file"));
            assertEquals(8L, err.get("line"));
            List<Object> nodes = (List<Object>) tree.get("nodes");
            List<Object> names = nodes.stream().map(n -> ((Map<String, Object>) n).get("name")).toList();
            assertEquals(List.of("admin", "auth", "checks", "items", "broken.http", "missing-var.http"), names);
            Map<String, Object> brokenFile = (Map<String, Object>) nodes.get(4);
            assertEquals(true, brokenFile.get("hasErrors"));
            Map<String, Object> badReq = (Map<String, Object>) ((List<Object>) brokenFile.get("children")).get(1);
            assertEquals(false, badReq.get("runnable"));
            assertEquals("broken.http#2", badReq.get("id"));
            assertEquals(null, badReq.get("lastResult"));

            Map<String, Object> envs = json("GET", "/api/envs", null, 200);
            assertEquals(List.of("dev", "staging"), envs.get("envs"));
            assertEquals("dev", envs.get("defaultEnv"));
            assertEquals(true, envs.get("privateFile"));
            assertEquals(List.of(), envs.get("warnings"));

            Map<String, Object> login = json("GET", "/api/requests/" + enc("auth/login.http#1") + "?env=dev", null, 200);
            Map<String, Object> preview = (Map<String, Object>) login.get("preview");
            assertContains((String) preview.get("body"), "\"password\": \"***\"");
            assertContains((String) preview.get("url"), "http://127.0.0.1:" + api.getAddress().getPort() + "/auth/login");
            assertEquals(List.of(Json.obj("var", "token", "path", "$.token")), login.get("captures"));
            assertEquals(List.of(), login.get("missingVars"));

            Map<String, Object> me = json("GET", "/api/requests/" + enc("auth/login.http#2") + "?env=dev", null, 200);
            assertEquals(List.of("token"), me.get("captureVars"));
            assertEquals(List.of(), me.get("missingVars"));
            assertContains((String) ((Map<String, Object>) ((List<Object>) ((Map<String, Object>) me.get("preview")).get("headers")).get(0)).get("value"), "{{token}}");

            Map<String, Object> missing = json("GET", "/api/requests/" + enc("missing-var.http#1"), null, 200);
            assertEquals(List.of("itemId"), missing.get("missingVars"));

            Map<String, Object> implicit = json("GET", "/api/requests/" + enc("checks/cookies.http#1"), null, 200);
            assertEquals(List.of(Json.obj("text", "status < 400", "implicit", true)), implicit.get("expects"));

            Map<String, Object> skipped = json("GET", "/api/requests/" + enc("broken.http#2"), null, 200);
            assertEquals(8L, ((Map<String, Object>) skipped.get("error")).get("line"));

            Map<String, Object> handler = json("GET", "/api/requests/" + enc("checks/unsupported.http#1"), null, 200);
            assertContains(((List<Object>) handler.get("warnings")).get(0).toString(), "미지원 스크립트");

            json("GET", "/api/requests/" + enc("nope.http#1"), null, 404);
            json("GET", "/api/unknown", null, 404);
            json("DELETE", "/api/tree", null, 405);
            assertEquals(6, ((List<Object>) json("POST", "/api/reload", null, 200).get("nodes")).size());

            HttpResponse<String> index = call("GET", "/", null);
            if (WebServer.class.getResource("/web/index.html") != null) {
                assertEquals(200, index.statusCode());
                assertContains(index.headers().firstValue("Content-Type").orElse(""), "text/html");
            } else {
                assertEquals(404, index.statusCode());
            }
            assertEquals(404, call("GET", "/../../etc/passwd", null).statusCode());
            assertNoSecrets();
        } finally {
            stop();
        }
    }

    @Test
    public void runNoteCompareRerunAndReport() throws Exception {
        start();
        try {
            String first = startRun(SMOKE, "태그: smoke");
            Map<String, Object> run1 = waitDone(first);
            assertEquals("done", run1.get("state"));
            assertEquals(List.of("auth/login.http#1", "auth/login.http#2", "items/items.http#1"), List.copyOf(statusById(run1).keySet()));
            assertEquals(Json.obj("pass", 3L, "fail", 0L, "error", 0L, "skipped", 0L), run1.get("counts"));
            assertEquals(Json.obj("done", 3L, "total", 3L, "current", null), run1.get("progress"));
            assertEquals(null, ((Map<String, Object>) run1.get("comparison")).get("previousRunId"));
            json("POST", "/api/runs/" + first + "/rerun-failed", null, 400);

            TestSupport.http("POST", "http://127.0.0.1:" + api.getAddress().getPort() + "/admin/state", "{\"broken\": true}");
            String second = startRun(SMOKE, "태그: smoke");
            Map<String, Object> run2 = waitDone(second);
            assertEquals(Map.of("auth/login.http#1", "pass", "auth/login.http#2", "fail", "items/items.http#1", "fail"), statusById(run2));
            Map<String, Object> cmp2 = (Map<String, Object>) run2.get("comparison");
            assertEquals(first, cmp2.get("previousRunId"));
            assertEquals(Map.of("auth/login.http#2", "newFail", "items/items.http#1", "newFail"), cmp2.get("byRequest"));

            Map<String, Object> failed = (Map<String, Object>) ((List<Object>) run2.get("results")).get(1);
            Map<String, Object> assertion = (Map<String, Object>) ((List<Object>) failed.get("assertions")).get(0);
            assertEquals("200", assertion.get("expected"));
            assertEquals("500", assertion.get("actual"));

            assertEquals(true, json("PUT", "/api/runs/" + second + "/results/1/note", Json.obj("note", "장애 재현 <확인>"), 200).get("ok"));
            json("PUT", "/api/runs/" + second + "/results/99/note", Json.obj("note", "x"), 404);
            json("PUT", "/api/runs/" + second + "/results/1/note", Json.obj("nope", 1), 400);
            String file = TestSupport.read(dir.resolve(".httpdeck/runs/" + second + ".json"));
            assertContains(file, "장애 재현 <확인>");
            assertEquals("장애 재현 <확인>", ((Map<String, Object>) ((List<Object>) waitDone(second).get("results")).get(1)).get("note"));

            TestSupport.http("POST", "http://127.0.0.1:" + api.getAddress().getPort() + "/admin/state", "{\"broken\": false}");
            String third = (String) json("POST", "/api/runs/" + second + "/rerun-failed", null, 200).get("runId");
            Map<String, Object> run3 = waitDone(third);
            assertEquals(List.of("auth/login.http#1", "auth/login.http#2", "items/items.http#1"), List.copyOf(statusById(run3).keySet()));
            assertEquals(Json.obj("pass", 3L, "fail", 0L, "error", 0L, "skipped", 0L), run3.get("counts"));
            Map<String, Object> cmp3 = (Map<String, Object>) run3.get("comparison");
            assertEquals(second, cmp3.get("previousRunId"));
            assertEquals(Map.of("auth/login.http#2", "recovered", "items/items.http#1", "recovered"), cmp3.get("byRequest"));
            assertContains((String) run3.get("scope"), "실패만 다시 실행");

            List<Object> runs = (List<Object>) json("GET", "/api/runs", null, 200).get("runs");
            assertEquals(List.of(third, second, first), runs.stream().map(r -> ((Map<String, Object>) r).get("id")).toList());

            Map<String, Object> tree = json("GET", "/api/tree", null, 200);
            Map<String, Object> authFolder = (Map<String, Object>) ((List<Object>) tree.get("nodes")).get(1);
            Map<String, Object> loginFile = (Map<String, Object>) ((List<Object>) authFolder.get("children")).get(0);
            Map<String, Object> meNode = (Map<String, Object>) ((List<Object>) loginFile.get("children")).get(1);
            assertEquals(Json.obj("status", "pass", "runId", third, "index", 1L), meNode.get("lastResult"));

            HttpResponse<String> report = call("GET", "/api/runs/" + second + "/report", null);
            assertEquals(200, report.statusCode());
            assertContains(report.headers().firstValue("Content-Type").orElse(""), "text/html");
            assertEquals("attachment; filename=\"httpdeck-" + second + ".html\"", report.headers().firstValue("Content-Disposition").orElse(""));
            assertContains(report.body(), "장애 재현 &lt;확인&gt;");
            assertContains(report.body(), "새 실패");
            assertTrue(!report.body().matches("(?s).*(src|href)=\"(https?:)?//.*"), "self-contained report");
            json("GET", "/api/runs/20990101-000000-000000", null, 404);

            assertNoSecrets();
        } finally {
            stop();
        }
    }

    @Test
    public void stopAndOneRunAtATime() throws Exception {
        start();
        try {
            String runId = startRun(List.of("checks/slow.http#1", "items/items.http#1", "items/items.http#2"), "느린 실행");
            json("POST", "/api/runs", Json.obj("env", "dev", "ids", List.of("items/items.http#1")), 409);
            Map<String, Object> live = json("GET", "/api/runs/" + runId, null, 200);
            assertEquals("running", live.get("state"));
            assertEquals(3L, ((Map<String, Object>) live.get("progress")).get("total"));
            assertEquals(true, json("POST", "/api/runs/" + runId + "/stop", null, 200).get("ok"));
            Map<String, Object> run = waitDone(runId);
            assertEquals("stopped", run.get("state"));
            assertEquals(Map.of("checks/slow.http#1", "skipped", "items/items.http#1", "skipped", "items/items.http#2", "skipped"), statusById(run));
            json("POST", "/api/runs", Json.obj("env", "nope", "ids", List.of("items/items.http#1")), 400);
            json("POST", "/api/runs", Json.obj("env", "dev", "ids", List.of()), 400);
            json("POST", "/api/runs", "not an object", 400);
            String again = startRun(List.of("items/items.http#1"), "다시");
            assertEquals("done", waitDone(again).get("state"));
        } finally {
            stop();
        }
    }

    /** The preview shows an error instead of a {@code < file} body outside the folder. */
    @Test
    public void previewRefusesBodyFileOutsideFolder() throws Exception {
        start();
        try {
            Path outside = TestSupport.tempDir().resolve("secret.txt");
            TestSupport.write(outside, "OUTSIDE-SECRET");
            TestSupport.write(dir.resolve("escape.http"), """
                    ### relative
                    POST http://127.0.0.1:1/

                    < ../%s/secret.txt

                    ### absolute
                    POST http://127.0.0.1:1/

                    < %s
                    """.formatted(outside.getParent().getFileName(), outside.toAbsolutePath()));
            json("POST", "/api/reload", null, 200);
            for (String id : List.of("escape.http#1", "escape.http#2")) {
                Map<String, Object> detail = json("GET", "/api/requests/" + enc(id), null, 200);
                String body = (String) ((Map<String, Object>) detail.get("preview")).get("body");
                assertContains(body, "작업 폴더 밖");
                assertNotContains(body, "OUTSIDE-SECRET");
            }
            Map<String, Object> inside = json("GET", "/api/requests/" + enc("items/create.http#1"), null, 200);
            assertContains((String) ((Map<String, Object>) inside.get("preview")).get("body"), "포도");
        } finally {
            stop();
        }
    }

    private void assertNoSecrets() throws Exception {
        List<String> texts = new ArrayList<>(bodies);
        Path runs = dir.resolve(".httpdeck/runs");
        if (Files.isDirectory(runs)) {
            try (Stream<Path> s = Files.list(runs)) {
                for (Path p : s.toList()) {
                    texts.add(Files.readString(p));
                }
            }
        }
        for (String t : texts) {
            assertNotContains(t, TestSupport.PASSWORD);
            assertNotContains(t, TestSupport.API_KEY);
        }
    }

    /** Parallel note saves on a finished run (loaded from disk, not the active run) must all persist. */
    @Test
    public void parallelNotesOnStoredRunAllPersist() throws Exception {
        api = TestSupport.startFakeApi();
        dir = TestSupport.copyExamples(api.getAddress().getPort());
        RunRecord seeded = Runner.newRecord("dev", "seed", List.copyOf(Workspace.load(dir).requests()).subList(0, 6));
        seeded.results.forEach(r -> r.status = "pass");
        seeded.state = RunRecord.DONE;
        new RunStore(dir).save(seeded);
        server = new WebServer(dir, 0, "dev", Duration.ofSeconds(10));
        server.start();
        try {
            for (int round = 0; round < 5; round++) {
                CountDownLatch go = new CountDownLatch(1);
                List<Thread> threads = new ArrayList<>();
                List<Integer> statuses = java.util.Collections.synchronizedList(new ArrayList<>());
                for (int i = 0; i < 6; i++) {
                    String path = "/api/runs/" + seeded.id + "/results/" + i + "/note";
                    String note = "round " + round + " note " + i;
                    threads.add(Thread.ofPlatform().start(() -> {
                        try {
                            go.await();
                            statuses.add(TestSupport.http("PUT", server.url() + path.substring(1), Json.write(Json.obj("note", note))).statusCode());
                        } catch (Exception e) {
                            statuses.add(-1);
                        }
                    }));
                }
                go.countDown();
                for (Thread t : threads) {
                    t.join(10_000);
                }
                assertEquals(List.of(200, 200, 200, 200, 200, 200), statuses);
                RunRecord stored = new RunStore(dir).load(seeded.id);
                for (int i = 0; i < 6; i++) {
                    assertEquals("round " + round + " note " + i, stored.results.get(i).note, "note " + i + " in round " + round);
                }
            }
        } finally {
            stop();
        }
    }

    /** A run saved as "running" by an earlier server that was killed is served as stopped, so the UI stops polling. */
    @Test
    public void staleRunningRunFromEarlierProcessIsStopped() throws Exception {
        api = TestSupport.startFakeApi();
        dir = TestSupport.copyExamples(api.getAddress().getPort());
        RunRecord stale = Runner.newRecord("dev", "seed", List.copyOf(Workspace.load(dir).requests()).subList(0, 2));
        stale.results.get(0).status = "pass";
        new RunStore(dir).save(stale);
        server = new WebServer(dir, 0, "dev", Duration.ofSeconds(10));
        server.start();
        try {
            Map<String, Object> listed = (Map<String, Object>) ((List<Object>) json("GET", "/api/runs", null, 200).get("runs")).get(0);
            assertEquals("stopped", listed.get("state"));
            Map<String, Object> run = json("GET", "/api/runs/" + stale.id, null, 200);
            assertEquals("stopped", run.get("state"));
            assertEquals(List.of("pass", "skipped"), List.copyOf(statusById(run).values()));
        } finally {
            stop();
        }
    }

    /** Raw HTTP/1.1 exchange, so the Host header can be anything; returns the status code. */
    private int rawStatus(String method, String path, String host, String contentType, String body) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        try (Socket s = new Socket("127.0.0.1", server.port())) {
            String head = method + " " + path + " HTTP/1.1\r\nHost: " + host + "\r\nConnection: close\r\n"
                    + (contentType == null ? "" : "Content-Type: " + contentType + "\r\n")
                    + "Content-Length: " + b.length + "\r\n\r\n";
            s.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
            s.getOutputStream().write(b);
            s.getOutputStream().flush();
            String status = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8).split("\r\n", 2)[0];
            return Integer.parseInt(status.split(" ")[1]);
        }
    }

    private HttpResponse<String> send(String method, String path, String contentType, String origin, String body) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(server.url() + path.substring(1)))
                    .method(method, HttpRequest.BodyPublishers.ofString(body));
            if (contentType != null) {
                b.header("Content-Type", contentType);
            }
            if (origin != null) {
                b.header("Origin", origin);
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }

    @Test
    public void rejectsForeignHostAndCrossSiteWrites() throws Exception {
        start();
        try {
            int port = server.port();
            String runBody = Json.write(Json.obj("env", "dev", "ids", List.of("items/items.http#1"), "scope", "x"));
            assertEquals(200, rawStatus("GET", "/api/tree", "localhost:" + port, null, ""));
            assertEquals(200, rawStatus("GET", "/api/tree", "[::1]:" + port, null, ""));
            assertEquals(403, rawStatus("GET", "/api/tree", "evil.example:" + port, null, ""));
            assertEquals(403, rawStatus("GET", "/", "evil.example", null, ""));
            assertEquals(403, rawStatus("POST", "/api/runs", "evil.example:" + port, "application/json", runBody));

            HttpResponse<String> plain = send("POST", "/api/runs", "text/plain", "http://evil.example", runBody);
            assertEquals(403, plain.statusCode());
            assertContains(plain.body(), "\"error\"");
            assertEquals(403, send("POST", "/api/runs", "text/plain", null, runBody).statusCode());
            assertEquals(403, send("POST", "/api/runs", "application/json", "http://evil.example", runBody).statusCode());
            assertEquals(403, send("POST", "/api/runs", "application/json", "null", runBody).statusCode());
            assertEquals(403, send("POST", "/api/runs", "application/jsonp", null, runBody).statusCode());
            assertEquals(List.of(), json("GET", "/api/runs", null, 200).get("runs"));
            assertTrue(!Files.exists(dir.resolve(".httpdeck/runs")), "no run started");

            HttpResponse<String> ok = send("POST", "/api/runs", "application/json; charset=utf-8", "http://127.0.0.1:" + port, runBody);
            assertEquals(200, ok.statusCode(), ok.body());
            assertEquals("done", waitDone((String) ((Map<String, Object>) Json.parse(ok.body())).get("runId")).get("state"));
        } finally {
            stop();
        }
    }

    private String recordFailedWho(String profile, List<String> overrideNames) throws Exception {
        RunRecord rec = Runner.newRecord("dev", "프로필: p", List.of(Workspace.load(dir).request("pf/who.http#1")));
        rec.results.get(0).status = "fail";
        rec.state = RunRecord.DONE;
        rec.profile = profile;
        rec.overrideNames = overrideNames;
        new RunStore(dir).save(rec);
        return rec.id;
    }

    @Test
    public void rerunOfProfileRunUsesProfileVarsAndKeepsProfile() throws Exception {
        start();
        try {
            TestSupport.write(dir.resolve("pf/who.http"), "@who = file\n\n### who\nGET {{baseUrl}}/echo?who={{who}}\n");
            TestSupport.write(dir.resolve("httpdeck.profiles.json"),
                    "{\"p\": {\"env\": \"dev\", \"vars\": {\"who\": \"profile-{{apiKey}}\"}}}");
            json("POST", "/api/reload", null, 200);

            String prev = recordFailedWho("p", List.of());
            Map<String, Object> run = waitDone((String) json("POST", "/api/runs/" + prev + "/rerun-failed", null, 200).get("runId"));
            assertEquals("p", run.get("profile"));
            Map<String, Object> sent = (Map<String, Object>) ((Map<String, Object>) ((List<Object>) run.get("results")).get(0)).get("request");
            assertContains((String) sent.get("url"), "who=profile-***");
            assertNotContains(TestSupport.read(dir.resolve(".httpdeck/runs/" + run.get("id") + ".json")), TestSupport.API_KEY);

            // the profile is re-read at rerun time
            TestSupport.write(dir.resolve("httpdeck.profiles.json"), "{\"other\": {}}");
            assertContains((String) json("POST", "/api/runs/" + prev + "/rerun-failed", null, 400).get("error"), "'p'");
            TestSupport.write(dir.resolve("httpdeck.profiles.json"), "{bad");
            assertContains((String) json("POST", "/api/runs/" + prev + "/rerun-failed", null, 400).get("error"), "httpdeck.profiles.json");

            // a run without a profile still reruns without profile vars
            String plain = recordFailedWho(null, List.of());
            Map<String, Object> run2 = waitDone((String) json("POST", "/api/runs/" + plain + "/rerun-failed", null, 200).get("runId"));
            assertEquals(null, run2.get("profile"));
            assertContains((String) ((Map<String, Object>) ((Map<String, Object>) ((List<Object>) run2.get("results")).get(0))
                    .get("request")).get("url"), "who=file");
            assertNoSecrets();
        } finally {
            stop();
        }
    }

    @Test
    public void rerunOfVarRunIsRejected() throws Exception {
        start();
        try {
            TestSupport.write(dir.resolve("pf/who.http"), "### who\nGET {{baseUrl}}/echo?who=1\n");
            json("POST", "/api/reload", null, 200);
            String id = recordFailedWho(null, List.of("who"));
            Map<String, Object> err = json("POST", "/api/runs/" + id + "/rerun-failed", null, 400);
            assertEquals("--var 값으로 실행한 기록은 UI에서 다시 실행할 수 없습니다. CLI로 다시 실행해 주십시오.", err.get("error"));
        } finally {
            stop();
        }
    }
}
