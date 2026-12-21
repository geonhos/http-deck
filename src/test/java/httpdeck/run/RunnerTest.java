package httpdeck.run;

import com.sun.net.httpserver.HttpServer;
import httpdeck.env.Environments;
import httpdeck.env.Masker;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.parse.RequestSpec;
import httpdeck.store.ReportWriter;
import httpdeck.store.ResultEntry;
import httpdeck.store.RunRecord;
import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static httpdeck.testing.Assert.assertContains;
import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertNotContains;
import static httpdeck.testing.Assert.assertTrue;

/** Runner against the in-process fake API. */
public class RunnerTest {
    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u([0-9a-fA-F]{4})");

    private static RunRecord run(Path dir, String env, Duration timeout) {
        Workspace ws = Workspace.load(dir);
        List<RequestSpec> specs = List.copyOf(ws.requests());
        RunRecord rec = Runner.newRecord(env, "test", specs);
        new Runner(ws, Environments.load(dir), env, timeout).run(rec, specs, r -> { });
        return rec;
    }

    @Test
    public void restrictedHeadersTruncationTimeoutAndMissingCapture() throws Exception {
        HttpServer api = TestSupport.startFakeApi();
        try {
            int port = api.getAddress().getPort();
            Path dir = TestSupport.tempDir();
            TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {\"baseUrl\": \"http://127.0.0.1:" + port + "\"}}");
            TestSupport.write(dir.resolve("a.http"), """
                    ### restricted headers are dropped
                    GET {{baseUrl}}/echo
                    Host: evil.example
                    Connection: close
                    Content-Length: 99
                    Expect: 100-continue
                    Upgrade: h2c
                    X-Fine: yes

                    ### big body
                    # @expect body contains "xxx"
                    GET {{baseUrl}}/big?kb=300

                    ### capture fails
                    # @capture token = $.nope
                    GET {{baseUrl}}/items

                    ### uses failed capture
                    GET {{baseUrl}}/me
                    Authorization: Bearer {{token}}

                    ### slow
                    GET {{baseUrl}}/slow?ms=3000

                    ### connection refused
                    GET http://127.0.0.1:1/
                    """);
            RunRecord rec = run(dir, "dev", Duration.ofSeconds(1));
            ResultEntry restricted = rec.results.get(0);
            assertEquals("pass", restricted.status);
            assertEquals(5, restricted.warnings.size());
            assertContains(restricted.response.body(), "\"x-fine\":\"yes\"");
            assertTrue(!restricted.response.body().contains("evil.example"), "Host header not sent");

            ResultEntry big = rec.results.get(1);
            assertEquals("pass", big.status);
            assertTrue(big.response.truncated(), "truncated flag");
            assertEquals(Runner.MAX_BODY_BYTES, big.response.body().length());

            assertContains(rec.results.get(2).warnings.get(0), "캡처 실패");
            ResultEntry me = rec.results.get(3);
            assertEquals("error", me.status);
            assertContains(me.error, "token");
            assertEquals(null, me.response);

            assertEquals("error", rec.results.get(4).status);
            assertContains(rec.results.get(4).error, "시간 초과");
            assertEquals("error", rec.results.get(5).status);
            assertEquals(RunRecord.DONE, rec.state);
        } finally {
            api.stop(0);
        }
    }

    @Test
    public void stopSkipsRemaining() throws Exception {
        HttpServer api = TestSupport.startFakeApi();
        try {
            int port = api.getAddress().getPort();
            Path dir = TestSupport.tempDir();
            TestSupport.write(dir.resolve("a.http"), ("### one\nGET http://127.0.0.1:%d/slow?ms=2000\n\n"
                    + "### two\nGET http://127.0.0.1:%d/items\n").formatted(port, port));
            Workspace ws = Workspace.load(dir);
            List<RequestSpec> specs = List.copyOf(ws.requests());
            RunRecord rec = Runner.newRecord(null, "test", specs);
            Runner runner = new Runner(ws, Environments.load(dir), null, Duration.ofSeconds(30));
            Thread t = Thread.ofPlatform().start(() -> runner.run(rec, specs, r -> { }));
            Thread.sleep(300);
            long stopAt = System.nanoTime();
            runner.stop();
            t.join(5000);
            assertTrue((System.nanoTime() - stopAt) / 1_000_000 < 1500, "stop cancels the request in flight");
            assertEquals(RunRecord.STOPPED, rec.state);
            assertEquals("skipped", rec.results.get(0).status);
            assertEquals("skipped", rec.results.get(1).status);
        } finally {
            api.stop(0);
        }
    }

    /** Secrets the masker's text forms used to miss: an escaped slash, non-ASCII escapes, and a mix only JSON decoding reveals. */
    @Test
    public void escapedSecretsInJsonBodiesAreMasked() throws Exception {
        List<String> bodies = List.of(
                "{\"p\":\"a\\/b-secret\"}",
                "{\"p\":\"pässwörd\"}",
                "{\"p\":\"p\\u00e4ssw\\u00f6rd\"}",
                "{\"p\":\"p\\u00E4ssw\\u00F6rd\"}",
                "{\"a\\/b-sec\\u0072et\":[\"x a\\/b-sec\\u0072et\"],\"q\":\"p\\u00e4ssw\\u00f6r\\u0064\"}");
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            byte[] b = bodies.get(Integer.parseInt(ex.getRequestURI().getPath().substring(1))).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        try {
            Path dir = TestSupport.tempDir();
            TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {}}");
            TestSupport.write(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"a\": \"a/b-secret\", \"b\": \"pässwörd\"}}");
            StringBuilder http = new StringBuilder();
            for (int i = 0; i < bodies.size(); i++) {
                http.append("### r").append(i).append("\nGET http://127.0.0.1:").append(server.getAddress().getPort()).append('/').append(i).append("\n\n");
            }
            TestSupport.write(dir.resolve("a.http"), http.toString());
            RunRecord rec = run(dir, "dev", Duration.ofSeconds(5));
            Masker masker = Environments.load(dir).masker();
            String report = ReportWriter.write(rec, Json.obj("previousRunId", null, "byRequest", Map.of()), masker);
            for (ResultEntry r : rec.results) {
                assertEquals("pass", r.status, r.name);
                String stored = r.response.body();
                String pretty = Json.pretty(Json.parse(stored));
                for (String secret : List.of("a/b-secret", "pässwörd")) {
                    assertNotContains(stored, secret);
                    assertNotContains(pretty, secret);
                    assertNotContains(report, secret);
                }
                assertContains(stored, "***");
            }
        } finally {
            server.stop(0);
        }
    }

    /** Go- and .NET-style partial escapes of a secret in the body and a header must not leak through any stored field. */
    @Test
    public void partiallyEscapedSecretsLeakNowhere() throws Exception {
        String secret = "p&ss+w'rd";
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            byte[] b = "{\"t\":\"p\\u0026ss+w'rd\"}".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.getResponseHeaders().set("X-Echo", "p\\u0026ss\\u002Bw\\u0027rd");
            ex.sendResponseHeaders(200, b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        server.start();
        try {
            Path dir = TestSupport.tempDir();
            TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {}}");
            TestSupport.write(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"pw\": \"p&ss+w'rd\"}}");
            TestSupport.write(dir.resolve("a.http"), """
                    ### leak
                    # @expect body contains "x"
                    # @expect body contains "ss"
                    # @expect header X-Echo contains "nope"
                    # @expect json $.t == "nope"
                    GET http://127.0.0.1:%d/
                    """.formatted(server.getAddress().getPort()));
            RunRecord rec = run(dir, "dev", Duration.ofSeconds(5));
            ResultEntry r = rec.results.get(0);
            assertEquals(4, r.assertions.size());
            assertTrue(r.assertions.get(1).passed(), "body contains \"ss\" passes");
            for (var a : r.assertions) {
                assertContains(a.actual(), "***");
            }
            String runJson = Json.write(rec.toJson());
            String report = ReportWriter.write(rec, Json.obj("previousRunId", null, "byRequest", Map.of()),
                    Environments.load(dir).masker());
            for (String out : List.of(runJson, report)) {
                assertNotContains(out, secret);
                assertNotContains(out, "u0026ss");
                assertNotContains(reveal(out), secret);
            }
        } finally {
            server.stop(0);
        }
    }

    /** A deeply nested JSON response is a failed check, not a crash: the run goes on and finishes. */
    @Test
    public void deeplyNestedJsonResponseDoesNotAbortRun() throws Exception {
        byte[] deep = "[".repeat(50_000).getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/deep", ex -> {
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, deep.length);
            ex.getResponseBody().write(deep);
            ex.close();
        });
        server.createContext("/ok", ex -> {
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.start();
        try {
            Path dir = TestSupport.tempDir();
            TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {}}");
            TestSupport.write(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"pw\": \"deep-secret\"}}");
            TestSupport.write(dir.resolve("a.http"), """
                    ### deep
                    # @expect json $ exists
                    # @capture x = $.a
                    GET http://127.0.0.1:%1$d/deep

                    ### after
                    GET http://127.0.0.1:%1$d/ok
                    """.formatted(server.getAddress().getPort()));
            RunRecord rec = run(dir, "dev", Duration.ofSeconds(5));
            assertEquals(RunRecord.DONE, rec.state);
            assertEquals("fail", rec.results.get(0).status);
            assertEquals("pass", rec.results.get(1).status);
        } finally {
            server.stop(0);
        }
    }

    /** A {@code < file} body must stay inside the workspace; a binary file is sent byte for byte. */
    @Test
    public void bodyFileMustStayInsideWorkspaceAndIsSentAsBytes() throws Exception {
        byte[] binary = {(byte) 0xff, 0, (byte) 0x80, 'a', (byte) 0xc3};
        List<byte[]> received = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", ex -> {
            received.add(ex.getRequestBody().readAllBytes());
            ex.sendResponseHeaders(200, -1);
            ex.close();
        });
        server.start();
        try {
            Path outer = TestSupport.tempDir();
            Path secret = outer.resolve("secret.txt");
            TestSupport.write(secret, "OUTSIDE-SECRET");
            Path dir = outer.resolve("ws");
            TestSupport.write(dir.resolve("sub/a.http"), """
                    ### relative escape
                    POST http://127.0.0.1:%1$d/

                    < ../../secret.txt

                    ### absolute escape
                    POST http://127.0.0.1:%1$d/

                    < %2$s

                    ### symlink escape
                    POST http://127.0.0.1:%1$d/

                    < link.txt

                    ### binary inside
                    POST http://127.0.0.1:%1$d/

                    < ../bin.dat
                    """.formatted(server.getAddress().getPort(), secret.toAbsolutePath()));
            Files.createSymbolicLink(dir.resolve("sub/link.txt"), secret);
            Files.write(dir.resolve("bin.dat"), binary);
            RunRecord rec = run(dir, null, Duration.ofSeconds(5));
            for (int i = 0; i < 3; i++) {
                ResultEntry r = rec.results.get(i);
                assertEquals("error", r.status, r.name);
                assertContains(r.error, "작업 폴더 밖");
                assertEquals(null, r.response);
            }
            assertNotContains(Json.write(rec.toJson()), "OUTSIDE-SECRET");
            assertEquals("pass", rec.results.get(3).status);
            assertEquals(1, received.size(), "only the request inside the workspace was sent");
            assertTrue(java.util.Arrays.equals(binary, received.get(0)), "binary body sent unchanged");
        } finally {
            server.stop(0);
        }
    }

    /** Undoes HTML entities and (repeatedly) JSON backslash escapes, exposing any decodable form of a secret. */
    private static String reveal(String s) {
        String out = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        String prev;
        do {
            prev = out;
            out = UNICODE_ESCAPE.matcher(out).replaceAll(m -> Matcher.quoteReplacement(String.valueOf((char) Integer.parseInt(m.group(1), 16))))
                    .replace("\\\\", "\\").replace("\\/", "/");
        } while (!out.equals(prev));
        return out;
    }
}
