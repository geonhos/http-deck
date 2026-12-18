package httpdeck.tests;

import fakeapi.FakeApi;
import httpdeck.json.Json;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static httpdeck.testing.Check.contains;
import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.isTrue;
import static httpdeck.testing.Check.notContains;

/** Integration tests: the real jar's {@code serve} command and its JSON API. */
public class ServeApiIT {
    private static FakeApi api;
    private static Path deck;
    private static Process server;
    private static String base;
    private static final HttpClient HTTP = HttpClient.newHttpClient();
    /** Every API response body seen, to check that no secret ever leaves the server. */
    private static final StringBuilder SEEN = new StringBuilder();

    public static void beforeAll() throws Exception {
        api = FakeApi.start(0, false);
        deck = Fixture.copyExamples(api.baseUrl());
        int port = Fixture.freePort();
        base = "http://127.0.0.1:" + port;
        server = new ProcessBuilder(Fixture.java(), "-jar", Fixture.jar().toString(), "serve", deck.toString(),
                "--port", String.valueOf(port), "--no-open", "--env", "dev")
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        long deadline = System.currentTimeMillis() + 20_000;
        while (true) {
            try {
                if (get("/api/ping").statusCode() == 200) {
                    break;
                }
            } catch (Exception e) {
                if (System.currentTimeMillis() > deadline) {
                    throw new AssertionError("serve did not start", e);
                }
                Thread.sleep(100);
            }
        }
    }

    public static void afterAll() throws Exception {
        if (server != null) {
            server.destroy();
            server.waitFor(5, TimeUnit.SECONDS);
        }
        api.stop();
        Fixture.deleteTree(deck);
    }

    private static HttpResponse<String> send(HttpRequest.Builder b) throws Exception {
        HttpResponse<String> r = HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        SEEN.append(r.body()).append('\n');
        return r;
    }

    private static HttpResponse<String> get(String path) throws Exception {
        return send(HttpRequest.newBuilder(URI.create(base + path)));
    }

    private static Map<String, Object> getJson(String path) throws Exception {
        HttpResponse<String> r = get(path);
        eq(200, r.statusCode(), path + " " + r.body());
        return Json.asMap(Json.parse(r.body()));
    }

    private static Map<String, Object> sendJson(String method, String path, Object body) throws Exception {
        HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body == null ? "" : Json.stringify(body))));
        eq(200, r.statusCode(), method + " " + path + " " + r.body());
        return Json.asMap(Json.parse(r.body()));
    }

    private static Map<String, Object> waitRun(String id) throws Exception {
        long deadline = System.currentTimeMillis() + 60_000;
        while (true) {
            Map<String, Object> run = getJson("/api/runs/" + id);
            if (!"running".equals(run.get("state"))) {
                return run;
            }
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("run did not finish");
            }
            Thread.sleep(100);
        }
    }

    private static Map<String, Object> result(Map<String, Object> run, String id) {
        for (Object o : Json.asList(run.get("results"))) {
            Map<String, Object> r = Json.asMap(o);
            if (id.equals(r.get("id"))) {
                return r;
            }
        }
        throw new AssertionError("no result for " + id);
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public void test1StaticFilesAndTree() throws Exception {
        HttpResponse<String> index = get("/");
        eq(200, index.statusCode());
        contains(index.headers().firstValue("content-type").orElse(""), "charset=utf-8");
        contains(index.body(), "http-deck");
        for (String f : List.of("/app.js", "/app.css")) {
            HttpResponse<String> r = get(f);
            eq(200, r.statusCode(), f);
            notContains(r.body(), "https://");
            notContains(r.body(), "http://");
        }
        notContains(index.body(), "https://");

        Map<String, Object> tree = getJson("/api/tree");
        eq(20L, tree.get("requestCount"));
        String tags = Json.stringify(tree.get("tags"));
        contains(tags, "\"smoke\"");
        contains(tags, "\"orders\"");
        String errors = Json.stringify(tree.get("errors"));
        contains(errors, "misc/broken.http");
        contains(errors, "\"line\":8");

        Map<String, Object> envs = getJson("/api/envs");
        eq(List.of("dev", "offline"), envs.get("envs"));
        eq("dev", envs.get("default"));
    }

    public void test2RequestPreviewMasksSecretsAndShowsUndefined() throws Exception {
        Map<String, Object> login = getJson("/api/requests/" + enc("auth/login.http#1") + "?env=dev");
        Map<String, Object> preview = Json.asMap(login.get("preview"));
        contains((String) preview.get("body"), "\"password\": \"***\"");
        contains((String) preview.get("url"), api.baseUrl());
        eq(List.of(), preview.get("undefined"));

        Map<String, Object> me = getJson("/api/requests/" + enc("auth/login.http#2") + "?env=dev");
        eq(List.of("token"), Json.asMap(me.get("preview")).get("fromCapture"));

        Map<String, Object> missing = getJson("/api/requests/" + enc("misc/missing-var.http#1") + "?env=dev");
        eq(List.of("undefinedOwner"), Json.asMap(missing.get("preview")).get("undefined"));

        Map<String, Object> broken = getJson("/api/requests/" + enc("misc/broken.http#2") + "?env=dev");
        contains(Json.stringify(broken.get("errors")), "\"line\":8");

        eq(404, get("/api/requests/" + enc("nope.http#1")).statusCode());
    }

    public void test3RunAllWithNotesAndReport() throws Exception {
        Map<String, Object> started = sendJson("POST", "/api/runs",
                Json.obj("env", "dev", "selection", Json.obj("kind", "all", "label", "전체")));
        String id = (String) started.get("runId");
        eq(20L, started.get("total"));
        Map<String, Object> run = waitRun(id);
        eq("done", run.get("state"));
        Map<String, Object> counts = Json.asMap(run.get("counts"));
        eq(16L, counts.get("pass"), Json.stringify(counts));
        eq(1L, counts.get("fail"));
        eq(1L, counts.get("error"));
        eq(2L, counts.get("skipped"));
        eq("pass", result(run, "auth/login.http#2").get("status"), "capture token used");

        // QA note is saved to the run file; secrets in notes are masked too.
        Map<String, Object> failed = result(run, "catalog/items.http#2");
        long index = (Long) failed.get("index");
        sendJson("PUT", "/api/runs/" + id + "/results/" + index + "/note",
                Json.obj("note", "알려진 이슈 #12 확인 필요 " + FakeApi.PASSWORD));
        List<Path> files = Fixture.runFiles(deck);
        Path file = files.stream().filter(p -> p.getFileName().toString().endsWith("-" + id + ".json")).findFirst().orElseThrow();
        String saved = Files.readString(file, StandardCharsets.UTF_8);
        contains(saved, "알려진 이슈 #12 확인 필요 ***");
        Map<String, Object> again = getJson("/api/runs/" + id);
        eq("알려진 이슈 #12 확인 필요 ***", result(again, "catalog/items.http#2").get("note"));

        HttpResponse<String> report = get("/api/runs/" + id + "/report");
        eq(200, report.statusCode());
        contains(report.headers().firstValue("content-disposition").orElse(""), "attachment");
        contains(report.body(), "알려진 이슈 #12");
        notContains(report.body(), "<script");
        notContains(report.body(), "<link");

        Map<String, Object> list = getJson("/api/runs");
        List<Object> runs = Json.asList(list.get("runs"));
        isTrue(!runs.isEmpty(), "runs listed");
        eq(id, Json.asMap(runs.getFirst()).get("id"));
        eq("전체", Json.asMap(runs.getFirst()).get("scope"));
    }

    public void test4RerunFailedIncludesCaptureProducerAndShowsRecovery() throws Exception {
        api.setBroken(true);
        String first = (String) sendJson("POST", "/api/runs",
                Json.obj("env", "dev", "selection", Json.obj("kind", "tags", "tags", List.of("orders")))).get("runId");
        Map<String, Object> run1 = waitRun(first);
        eq("pass", result(run1, "orders/orders.http#1").get("status"));
        eq("fail", result(run1, "orders/orders.http#2").get("status"));
        eq("fail", result(run1, "orders/orders.http#3").get("status"));

        api.setBroken(false);
        Map<String, Object> rerun = sendJson("POST", "/api/runs/" + first + "/rerun-failed", null);
        eq(List.of("orders/orders.http#1", "orders/orders.http#2", "orders/orders.http#3"), rerun.get("ids"));
        Map<String, Object> run2 = waitRun((String) rerun.get("runId"));
        eq(first, run2.get("rerunOf"));
        eq("pass", result(run2, "orders/orders.http#2").get("status"));
        eq("pass", result(run2, "orders/orders.http#3").get("status"));
        Map<String, Object> compare = Json.asMap(run2.get("compare"));
        eq("recovered", compare.get("orders/orders.http#2"));
        eq("recovered", compare.get("orders/orders.http#3"));
        isTrue(!compare.containsKey("orders/orders.http#1"), "unchanged request has no mark");

        // And back: a pass that now fails is a new failure.
        api.setBroken(true);
        String third = (String) sendJson("POST", "/api/runs",
                Json.obj("env", "dev", "selection", Json.obj("kind", "ids", "ids", List.of("orders/orders.http#1", "orders/orders.http#2")))).get("runId");
        Map<String, Object> run3 = waitRun(third);
        eq("new-fail", Json.asMap(run3.get("compare")).get("orders/orders.http#2"));
        api.setBroken(false);
    }

    public void test5StopSkipsRemaining() throws Exception {
        String id = (String) sendJson("POST", "/api/runs", Json.obj("env", "dev", "selection",
                Json.obj("kind", "ids", "ids", List.of("catalog/items.http#3", "catalog/items.http#4", "misc/echo.http#1")))).get("runId");
        sendJson("POST", "/api/runs/" + id + "/stop", null);
        Map<String, Object> run = waitRun(id);
        eq("stopped", run.get("state"));
        eq("skipped", result(run, "misc/echo.http#1").get("status"));
    }

    public void test6PathSelectionAndReload() throws Exception {
        Map<String, Object> started = sendJson("POST", "/api/runs",
                Json.obj("env", "dev", "selection", Json.obj("kind", "path", "path", "auth")));
        eq(3L, started.get("total"));
        waitRun((String) started.get("runId"));
        Map<String, Object> single = sendJson("POST", "/api/runs",
                Json.obj("env", "dev", "selection", Json.obj("kind", "ids", "ids", List.of("misc/echo.http#1"))));
        eq(1L, single.get("total"));
        Map<String, Object> file = sendJson("POST", "/api/runs",
                Json.obj("env", "dev", "selection", Json.obj("kind", "path", "path", "misc/echo.http")));
        eq(6L, file.get("total"));
        waitRun((String) file.get("runId"));

        Files.writeString(deck.resolve("new.http"), "### 새 요청\nGET " + api.baseUrl() + "/health\n");
        Map<String, Object> tree = sendJson("POST", "/api/reload", null);
        eq(21L, tree.get("requestCount"));
        Files.delete(deck.resolve("new.http"));
        sendJson("POST", "/api/reload", null);
    }

    public void test7NoSecretInAnyResponse() throws Exception {
        List<String> ids = new ArrayList<>();
        for (Object o : Json.asList(getJson("/api/runs").get("runs"))) {
            ids.add((String) Json.asMap(o).get("id"));
        }
        for (String id : ids) {
            getJson("/api/runs/" + id);
            get("/api/runs/" + id + "/report");
        }
        String all = SEEN.toString();
        String files = Fixture.readAll(Fixture.runFiles(deck));
        for (String secret : Fixture.SECRETS) {
            notContains(all, secret);
            notContains(files, secret);
        }
        contains(all, "***");
    }

    /** Sends a raw HTTP/1.1 request so the Host header can be set (HttpClient does not allow it). */
    private static int rawStatus(String method, String path, String host, String origin) throws Exception {
        URI u = URI.create(base);
        try (java.net.Socket s = new java.net.Socket(u.getHost(), u.getPort())) {
            String req = method + " " + path + " HTTP/1.1\r\nHost: " + host + "\r\n"
                    + (origin == null ? "" : "Origin: " + origin + "\r\n")
                    + "Content-Type: text/plain\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}";
            s.getOutputStream().write(req.getBytes(StandardCharsets.US_ASCII));
            String head = new String(s.getInputStream().readNBytes(12), StandardCharsets.US_ASCII);
            return Integer.parseInt(head.substring(9, 12));
        }
    }

    public void test8RejectsOtherSitesAndForeignHosts() throws Exception {
        String self = URI.create(base).getAuthority();
        // DNS rebinding: a foreign Host is refused for reads too.
        eq(403, rawStatus("GET", "/api/tree", "evil.example:" + URI.create(base).getPort(), null));
        eq(403, rawStatus("GET", "/", "evil.example", null));
        eq(200, rawStatus("GET", "/api/tree", self, null));
        eq(200, rawStatus("GET", "/api/ping", "localhost:" + URI.create(base).getPort(), null));
        // CSRF: a cross-site POST is refused; the UI's own origin is accepted.
        int before = Json.asList(getJson("/api/runs").get("runs")).size();
        eq(403, rawStatus("POST", "/api/reload", self, "http://evil.example"));
        eq(403, rawStatus("POST", "/api/reload", self, "null"));
        HttpResponse<String> evil = send(HttpRequest.newBuilder(URI.create(base + "/api/runs"))
                .header("Origin", "http://evil.example").header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("{\"env\":\"dev\",\"selection\":{\"kind\":\"all\"}}")));
        eq(403, evil.statusCode());
        eq(before, Json.asList(getJson("/api/runs").get("runs")).size(), "no run started");
        eq(200, rawStatus("POST", "/api/reload", self, base));
        HttpResponse<String> own = send(HttpRequest.newBuilder(URI.create(base + "/api/reload"))
                .header("Origin", base).POST(HttpRequest.BodyPublishers.noBody()));
        eq(200, own.statusCode(), own.body());
    }

    public void test9UnknownEnvIsRejected() throws Exception {
        HttpResponse<String> r = send(HttpRequest.newBuilder(URI.create(base + "/api/runs"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"env\":\"nope\",\"selection\":{\"kind\":\"all\"}}")));
        eq(400, r.statusCode(), r.body());
        contains(r.body(), "nope");
    }
}
