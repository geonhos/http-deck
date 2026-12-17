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
                eq(2L, ((Map<?, ?>) stopped.get("counts")).get("skipped"));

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
}
