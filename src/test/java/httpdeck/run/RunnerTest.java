package httpdeck.run;

import static httpdeck.testing.Assert.*;

import httpdeck.env.Environments;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.store.Report;
import httpdeck.store.RunStore;
import httpdeck.testing.Fake;
import httpdeck.testing.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

public class RunnerTest {
    static Path ws(Fake api, String http) throws Exception {
        Path d = Files.createTempDirectory("hdrun");
        Files.writeString(d.resolve("http-client.env.json"),
                "{\"dev\":{\"base\":\"" + api.base() + "\",\"email\":\"qa@example.com\"}}");
        Files.writeString(d.resolve("http-client.private.env.json"),
                "{\"dev\":{\"password\":\"" + Fake.constant("PASSWORD") + "\"}}");
        Files.writeString(d.resolve("a.http"), http);
        return d;
    }

    static final String LOGIN = """
            ### login
            # @capture token = $.token
            POST {{base}}/auth/login
            Content-Type: application/json

            {"email": "{{email}}", "password": "{{password}}"}
            """;

    static RunState run(Path dir, List<String> ids, Duration timeout) {
        Workspace w = Workspace.load(dir);
        Runner r = new Runner(w, Environments.load(dir), timeout);
        RunState s = new RunState("dev", "test", ids == null ? r.idsForTags(List.of()) : ids);
        r.execute(s, null);
        return s;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> result(RunState s, int i) {
        return (Map<String, Object>) ((List<Object>) s.toJson().get("results")).get(i);
    }

    @Test
    public void captureChainAndSecretMasked() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, LOGIN + """
                    ### me
                    # @expect status 200
                    # @expect json $.name == "QA 김"
                    GET {{base}}/me
                    Authorization: Bearer {{token}}

                    ### echo
                    POST {{base}}/echo

                    pw={{password}}
                    """);
            RunState s = run(d, null, Duration.ofSeconds(5));
            eq("pass", result(s, 0).get("status"));
            eq("pass", result(s, 1).get("status"), "me with captured token");
            eq("pass", result(s, 2).get("status"));
            String json = Json.write(s.toJson());
            notContains(json, Fake.constant("PASSWORD"));
            contains(json, "***");
        }
    }

    @Test
    public void failedCaptureMakesLaterRequestError() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, """
                    ### login wrong
                    # @capture token = $.nope
                    GET {{base}}/health

                    ### me
                    GET {{base}}/me
                    Authorization: Bearer {{token}}
                    """);
            RunState s = run(d, null, Duration.ofSeconds(5));
            contains(String.valueOf(result(s, 0).get("warnings")), "캡처 실패");
            eq("error", result(s, 1).get("status"));
            contains((String) result(s, 1).get("error"), "정의되지 않은 변수: token");
            eq(null, result(s, 1).get("response"));
        }
    }

    @Test
    public void unreachableAndTimeoutAreErrorsAndRunContinues() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, """
                    ### down
                    GET http://127.0.0.1:1/nothing

                    ### slow
                    GET {{base}}/slow?ms=3000

                    ### ok
                    GET {{base}}/health
                    """);
            RunState s = run(d, null, Duration.ofSeconds(1));
            eq("error", result(s, 0).get("status"));
            eq("error", result(s, 1).get("status"));
            contains((String) result(s, 1).get("error"), "시간 초과");
            eq("pass", result(s, 2).get("status"));
        }
    }

    @Test
    public void forbiddenHeaderDroppedRedirectsAndCookies() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, LOGIN + """
                    ### host header
                    GET {{base}}/health
                    Host: evil.test

                    ### follow
                    # @expect status 200
                    # @expect body contains "ok"
                    GET {{base}}/redirect

                    ### no follow
                    # @no-redirect
                    # @expect status 302
                    # @expect header Location == "/health"
                    GET {{base}}/redirect

                    ### cookie
                    # @expect json $.cookie contains "session="
                    GET {{base}}/cookie
                    """);
            RunState s = run(d, null, Duration.ofSeconds(5));
            eq("pass", result(s, 1).get("status"));
            contains(String.valueOf(result(s, 1).get("warnings")), "Host");
            eq("pass", result(s, 2).get("status"));
            eq("pass", result(s, 3).get("status"));
            eq("pass", result(s, 4).get("status"), "cookie jar shared in run: " + result(s, 4));
        }
    }

    @Test
    public void truncationParseErrorsAndStop() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, """
                    ### big
                    GET {{base}}/big

                    ### broken
                    # @expect nonsense
                    GET {{base}}/health

                    ### after
                    GET {{base}}/health
                    """);
            RunState s = run(d, null, Duration.ofSeconds(5));
            Map<?, ?> resp = (Map<?, ?>) result(s, 0).get("response");
            eq(true, resp.get("truncated"));
            eq(Runner.MAX_BODY, ((String) resp.get("body")).length());
            eq("skipped", result(s, 1).get("status"));
            eq("pass", result(s, 2).get("status"), "rest still runs");

            Workspace w = Workspace.load(d);
            Runner r = new Runner(w, Environments.load(d), Duration.ofSeconds(5));
            RunState st = new RunState("dev", "stop", r.idsForTags(List.of()));
            st.stop();
            r.execute(st, null);
            eq("stopped", st.toJson().get("status"));
            eq(3L, ((Map<?, ?>) st.toJson().get("counts")).get("skipped"));
        }
    }

    @Test
    public void rerunIncludesCaptureProducerAndStoreCompare() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, LOGIN + """
                    ### health
                    GET {{base}}/health

                    ### me
                    # @expect status 200
                    GET {{base}}/me
                    Authorization: Bearer {{token}}
                    """);
            api.setBroken(true);
            RunState first = run(d, null, Duration.ofSeconds(5));
            eq("fail", result(first, 2).get("status"));
            RunStore store = new RunStore(d);
            store.save(first);

            Workspace w = Workspace.load(d);
            Runner r = new Runner(w, Environments.load(d), Duration.ofSeconds(5));
            List<String> ids = r.rerunIds("dev", (List<?>) first.toJson().get("results"));
            eq(List.of("a.http#1", "a.http#3"), ids);

            api.setBroken(false);
            Thread.sleep(5);
            RunState second = new RunState("dev", "rerun", ids);
            r.execute(second, null);
            store.save(second);
            eq("pass", result(second, 1).get("status"));

            List<Map<String, Object>> all = store.all();
            eq(2, all.size());
            Map<String, String> cmp = RunStore.compare(all.get(0), all);
            eq(Map.of("a.http#3", "recovered"), cmp);

            eq(true, store.saveNote(first.id, 2, "서버 500 확인"));
            contains(Json.write(store.load(first.id)), "서버 500 확인");
            String html = Report.html(store.load(second.id), cmp);
            contains(html, "복구");
            notContains(html, Fake.constant("PASSWORD"));
            isTrue(Files.list(store.dir()).anyMatch(p -> p.getFileName().toString().matches("\\d{8}-\\d{6}-[0-9a-f]{8}\\.json")), "file name");
        }
    }

    @Test
    public void rerunIncludesProducerEvenWhenEnvHasPlaceholder() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, LOGIN + """
                    ### me
                    # @expect status 200
                    GET {{base}}/me
                    Authorization: Bearer {{token}}
                    """);
            // 환경에 자리표시 값이 있어도 실행 중에는 앞 요청의 @capture 값이 이깁니다.
            Files.writeString(d.resolve("http-client.env.json"),
                    "{\"dev\":{\"base\":\"" + api.base() + "\",\"email\":\"qa@example.com\",\"token\":\"placeholder\"}}");
            Workspace w = Workspace.load(d);
            Runner r = new Runner(w, Environments.load(d), Duration.ofSeconds(5));
            List<Object> results = List.of(Map.of("requestId", "a.http#2", "status", "fail"));
            eq(List.of("a.http#1", "a.http#2"), r.rerunIds("dev", results));
        }
    }

    @Test
    public void stopInterruptsRequestInFlight() throws Exception {
        try (Fake api = Fake.start()) {
            Path d = ws(api, """
                    ### slow
                    GET {{base}}/slow?ms=4000

                    ### after
                    GET {{base}}/health
                    """);
            Workspace w = Workspace.load(d);
            Runner r = new Runner(w, Environments.load(d), Duration.ofSeconds(10));
            RunState s = new RunState("dev", "test", r.idsForTags(List.of()));
            Thread t = new Thread(() -> r.execute(s, null));
            long t0 = System.nanoTime();
            t.start();
            Thread.sleep(300);
            s.stop();
            t.join(10_000);
            long ms = (System.nanoTime() - t0) / 1_000_000;
            isTrue(ms < 2000, "stop should end the run quickly, took " + ms + " ms");
            eq("stopped", s.toJson().get("status"));
            eq("skipped", result(s, 0).get("status"), String.valueOf(result(s, 0).get("error")));
            eq("skipped", result(s, 1).get("status"));
        }
    }
}
