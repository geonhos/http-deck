package httpdeck.tests;

import fakeapi.FakeApi;
import httpdeck.json.Json;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static httpdeck.testing.Check.contains;
import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.isTrue;
import static httpdeck.testing.Check.notContains;

/** Integration tests: the real jar's {@code run} command against the fake API. */
public class RunCommandIT {
    private static FakeApi api;
    private static Path deck;

    public static void beforeAll() throws Exception {
        api = FakeApi.start(0, false);
        deck = Fixture.copyExamples(api.baseUrl());
    }

    public static void afterAll() {
        api.stop();
        Fixture.deleteTree(deck);
    }

    private static Map<String, Object> lastRun() throws Exception {
        Map<String, Object> newest = null;
        for (Path p : Fixture.runFiles(deck)) {
            Map<String, Object> m = Json.asMap(Json.parse(Files.readString(p, StandardCharsets.UTF_8)));
            if (newest == null || Json.num(m, "startedAt", 0) > Json.num(newest, "startedAt", 0)) {
                newest = m;
            }
        }
        return newest;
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

    public void test1SmokeTagPassesWithExitZeroAndCaptureWorks() throws Exception {
        api.setBroken(false);
        Fixture.Result r = Fixture.runJar("run", deck.toString(), "--env", "dev", "--tag", "smoke");
        eq(0, r.code(), r.out());
        contains(r.out(), "통과 3 · 실패 0 · 오류 0 · 건너뜀 0");
        Map<String, Object> run = lastRun();
        eq("태그: smoke", run.get("scope"));
        Map<String, Object> me = result(run, "auth/login.http#2");
        eq("pass", me.get("status"));
        eq(200L, me.get("responseCode"));
        // The captured token was sent: it is not a secret, so it is visible in the stored request.
        String token = (String) Json.asMap(result(run, "auth/login.http#1").get("captures")).get("token");
        isTrue(token != null && token.startsWith("tok-"), "token captured: " + token);
        contains(Json.stringify(me.get("headers")), "Bearer " + token);
    }

    public void test2FailingTagExitsOne() throws Exception {
        Fixture.Result r = Fixture.runJar("run", deck.toString(), "--env", "dev", "--tag", "regression-demo");
        eq(1, r.code(), r.out());
        contains(r.out(), "✕ 실패");
        Map<String, Object> res = result(lastRun(), "catalog/items.http#2");
        eq("fail", res.get("status"));
        List<Object> asserts = Json.asList(res.get("assertions"));
        Map<String, Object> first = Json.asMap(asserts.getFirst());
        eq("99", first.get("expected"));
        eq("3", first.get("actual"));
    }

    public void test3BrokenApiFailsThenRecovers() throws Exception {
        api.setBroken(true);
        Fixture.Result broken = Fixture.runJar("run", deck.toString(), "--env", "dev", "--tag", "orders");
        eq(1, broken.code(), broken.out());
        contains(broken.out(), "500");
        api.setBroken(false);
        Fixture.Result ok = Fixture.runJar("run", deck.toString(), "--env", "dev", "--tag", "orders");
        eq(0, ok.code(), ok.out());
        contains(ok.out(), "▲ 복구");
        Map<String, Object> create = result(lastRun(), "orders/orders.http#3");
        eq("pass", create.get("status"));
        eq(201L, create.get("responseCode"));
        contains((String) create.get("body"), "\"quantity\": 2"); // body from < ./order.json
    }

    public void test4EveryExpectFormEvaluated() throws Exception {
        Fixture.Result r = Fixture.runJar("run", deck.toString(), "--env", "dev", "--tag", "catalog");
        eq(0, r.code(), r.out());
        Map<String, Object> res = result(lastRun(), "catalog/items.http#1");
        eq("pass", res.get("status"));
        List<Object> asserts = Json.asList(res.get("assertions"));
        eq(19, asserts.size());
        for (Object o : asserts) {
            Map<String, Object> a = Json.asMap(o);
            isTrue(a.get("expected") != null && a.get("actual") != null, "expected and actual recorded: " + a);
        }
        contains(Json.stringify(asserts), "size 3");
        contains((String) res.get("url"), "?page=1&size=3");
    }

    public void test5FullRunHandlesParseErrorsMissingVarsAndSecrets() throws Exception {
        Path report = deck.resolve("out/report.html");
        Fixture.Result r = Fixture.runJar("run", deck.toString(), "--env", "dev", "--report", report.toString());
        eq(1, r.code(), r.out());
        Map<String, Object> run = lastRun();
        eq("pass", result(run, "misc/broken.http#1").get("status"), "other request in broken file runs");
        Map<String, Object> bad = result(run, "misc/broken.http#2");
        eq("skipped", bad.get("status"));
        contains((String) bad.get("error"), "misc/broken.http:8");
        Map<String, Object> missing = result(run, "misc/missing-var.http#1");
        eq("error", missing.get("status"));
        contains((String) missing.get("error"), "undefinedOwner");
        isTrue(missing.get("responseCode") == null, "request not sent");
        eq("skipped", result(run, "misc/unsupported.http#1").get("status"));
        Map<String, Object> handler = result(run, "misc/echo.http#6");
        eq("pass", handler.get("status"));
        contains(Json.stringify(handler.get("warnings")), "미지원 스크립트");
        eq("pass", result(run, "misc/echo.http#3").get("status"), "@no-redirect sees 302");
        eq("pass", result(run, "misc/echo.http#5").get("status"), "cookie jar within a run");
        eq("pass", result(run, "misc/echo.http#2").get("status"), "redirect followed");

        Map<String, Object> echo = result(run, "misc/echo.http#1");
        eq("pass", echo.get("status"));
        contains((String) echo.get("responseBody"), "***");

        String runsText = Fixture.readAll(Fixture.runFiles(deck));
        String html = Files.readString(report, StandardCharsets.UTF_8);
        for (String secret : Fixture.SECRETS) {
            notContains(runsText, secret);
            notContains(html, secret);
            notContains(r.out(), secret);
        }
        // Report is a single self-contained file.
        notContains(html, "<script");
        notContains(html, "<link");
        notContains(html, "src=");
        notContains(html, "@import");
        contains(html, "실패 목록");
        contains(html, "QA 메모");
        contains(html, "일부러 틀린 기대값");
    }

    public void test6UnknownEnvAndUsageErrors() throws Exception {
        Fixture.Result r = Fixture.runJar("run", deck.toString(), "--env", "nope");
        eq(2, r.code(), r.out());
        contains(r.out(), "환경 'nope'");
        Fixture.Result r2 = Fixture.runJar("run", deck.toString());
        eq(2, r2.code(), r2.out());
        Fixture.Result r3 = Fixture.runJar("bogus");
        eq(2, r3.code(), r3.out());
        Fixture.Result r4 = Fixture.runJar("serve", deck.toString(), "--port", "70000", "--no-open");
        eq(2, r4.code(), r4.out());
        contains(r4.out(), "--port");
        notContains(r4.out(), "Exception");
    }

    public void test7TimeoutIsError() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-timeout");
        Files.writeString(dir.resolve("slow.http"), "GET " + api.baseUrl() + "/slow?ms=3000\n");
        Fixture.Result r = Fixture.runJar("run", dir.toString(), "--env", "dev", "--timeout", "1");
        eq(1, r.code(), r.out());
        contains(r.out(), "시간 초과");
        Fixture.deleteTree(dir);
    }

    public void test8ConnectionFailureIsError() throws Exception {
        Fixture.Result r = Fixture.runJar("run", deck.toString(), "--env", "offline", "--tag", "smoke");
        eq(1, r.code(), r.out());
        contains(r.out(), "연결 실패");
    }
}
