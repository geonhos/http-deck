package httpdeck.tests;

import com.sun.net.httpserver.HttpServer;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.parse.RequestSpec;
import httpdeck.run.Runner;
import httpdeck.store.RunRecord;

import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static httpdeck.testing.Check.contains;
import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.isTrue;
import static httpdeck.testing.Check.notContains;

/** In-process runner tests against a small local server with unusual responses. */
public class RunnerIT {
    private static final String SECRET = "hunter2-SECRET-9f3a";
    private static HttpServer server;
    private static String base;

    public static void beforeAll() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/deep", ex -> reply(ex, "[".repeat(200_000)));
        server.createContext("/ok", ex -> reply(ex, "{\"a\":1}"));
        // The secret crosses the 256 KB cut: plain truncation would keep its first bytes.
        server.createContext("/big", ex -> reply(ex, "x".repeat(Runner.MAX_BODY_BYTES - 6) + SECRET + "y".repeat(100)));
        // Over 256 KB as sent, but under it once the secret is masked: stored whole, so not "truncated".
        server.createContext("/fits", ex -> reply(ex, "x".repeat(Runner.MAX_BODY_BYTES - 6) + SECRET));
        // The secret written with a JSON escape: the raw text does not contain it, the decoded JSON does.
        server.createContext("/escaped", ex -> reply(ex, "{\"pw\":\"\\u0068unter2-SECRET-9f3a\",\"n\":1}"));
        server.createContext("/echo", ex -> reply(ex, new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public static void afterAll() {
        server.stop(0);
    }

    private static void reply(com.sun.net.httpserver.HttpExchange ex, String body) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    private static RunRecord run(String http) throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-runner");
        Files.writeString(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"pw\": \"" + SECRET + "\"}}");
        Files.writeString(dir.resolve("a.http"), http);
        Workspace ws = Workspace.load(dir);
        List<RequestSpec> specs = ws.requests;
        RunRecord run = Runner.prepare("dev", "test", specs, ws.masker);
        new Runner(ws, Duration.ofSeconds(10), null).execute(run, specs, new AtomicBoolean(false));
        Fixture.deleteTree(dir);
        return run;
    }

    public void testDeeplyNestedJsonResponseDoesNotEndTheRun() throws Exception {
        RunRecord run = run("### deep\n# @expect json $.a exists\n# @capture v = $.a\nGET " + base + "/deep\n\n"
                + "### next\n# @expect json $.a == 1\nGET " + base + "/ok\n");
        eq("done", run.state);
        Map<String, Object> deep = run.result(0);
        eq("fail", deep.get("status"), String.valueOf(deep));
        eq("pass", run.result(1).get("status"), String.valueOf(run.result(1)));
    }

    public void testTruncatedBodyHasNoSecretPrefix() throws Exception {
        RunRecord run = run("GET " + base + "/big\n");
        Map<String, Object> r = run.result(0);
        eq(true, r.get("truncated"));
        String body = (String) r.get("responseBody");
        notContains(body, "hunter");
        eq(Runner.MAX_BODY_BYTES, body.getBytes(StandardCharsets.UTF_8).length);
        contains(body, "***");

        Map<String, Object> fits = run("GET " + base + "/fits\n").result(0);
        eq(false, fits.get("truncated"), "nothing was cut");
        isTrue(((String) fits.get("responseBody")).endsWith("***"), "whole masked body kept");
    }

    public void testScopeLabelIsMasked() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-scope");
        Files.writeString(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"pw\": \"" + SECRET + "\"}}");
        Workspace ws = Workspace.load(dir);
        RunRecord run = Runner.prepare("dev", "검색: " + SECRET, List.of(), ws.masker);
        eq("검색: ***", run.scope);
        Fixture.deleteTree(dir);
    }

    public void testXmlClosingTagIsBodyNotFile() throws Exception {
        RunRecord run = run("POST " + base + "/echo\nContent-Type: application/xml\n\n<user>\n  <name>a</name>\n</user>\n");
        Map<String, Object> r = run.result(0);
        eq("pass", r.get("status"), String.valueOf(r));
        contains((String) r.get("responseBody"), "</user>");
    }

    public void testSecretWrittenWithJsonEscapeIsMasked() throws Exception {
        RunRecord run = run("# @expect json $.n == 1\nGET " + base + "/escaped\n");
        Map<String, Object> r = run.result(0);
        eq("pass", r.get("status"), String.valueOf(r));
        String body = (String) r.get("responseBody");
        notContains(Json.stringify(Json.parse(body)), SECRET);
        notContains(httpdeck.store.Report.html(run, Map.of()), SECRET);
    }
}
