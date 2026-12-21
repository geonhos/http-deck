package httpdeck.cli;

import com.sun.net.httpserver.HttpServer;
import httpdeck.json.Json;
import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static httpdeck.testing.Assert.assertContains;
import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertNotContains;
import static httpdeck.testing.Assert.assertTrue;

/** Runs the built jar as a subprocess against the fake API and a copy of examples/. */
public class CliIntegrationTest {
    private record Result(int exit, String output) {
    }

    private static Result runJar(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-jar", Path.of(System.getProperty("httpdeck.jar", "dist/httpdeck.jar")).toAbsolutePath().toString()));
        cmd.addAll(List.of(args));
        Path out = Files.createTempFile("httpdeck-cli", ".txt");
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(out.toFile()).start();
        if (!p.waitFor(60, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new AssertionError("CLI did not finish: " + cmd);
        }
        return new Result(p.exitValue(), Files.readString(out, StandardCharsets.UTF_8));
    }

    private static List<Path> runFiles(Path dir) throws IOException {
        Path runs = dir.resolve(".httpdeck/runs");
        if (!Files.isDirectory(runs)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(runs)) {
            return s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> result(Map<String, Object> run, String requestId) {
        for (Object o : (List<Object>) run.get("results")) {
            Map<String, Object> r = (Map<String, Object>) o;
            if (r.get("requestId").equals(requestId)) {
                return r;
            }
        }
        throw new AssertionError("no result for " + requestId);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void fullRunFailsWithIntendedFailuresAndMasksSecrets() throws Exception {
        HttpServer api = TestSupport.startFakeApi();
        try {
            Path dir = TestSupport.copyExamples(api.getAddress().getPort());
            Path report = dir.resolve("out/report.html");
            Result r = runJar("run", dir.toString(), "--env", "dev", "--report", report.toString());
            assertEquals(1, r.exit(), "exit code with intended failures; output:\n" + r.output());

            List<Path> files = runFiles(dir);
            assertEquals(1, files.size(), "one run file");
            assertTrue(files.get(0).getFileName().toString().matches("\\d{8}-\\d{6}-[0-9a-f]{6}\\.json"), "run file name");
            String json = TestSupport.read(files.get(0));
            Map<String, Object> run = (Map<String, Object>) Json.parse(json);
            assertEquals("done", run.get("state"));
            assertEquals("dev", run.get("env"));
            Map<String, Object> counts = (Map<String, Object>) run.get("counts");
            assertEquals(2L, counts.get("fail"));
            assertEquals(1L, counts.get("error"));
            assertEquals(2L, counts.get("skipped"));

            // @capture token used by the next request
            Map<String, Object> login = result(run, "auth/login.http#1");
            Map<String, Object> me = result(run, "auth/login.http#2");
            assertEquals("pass", login.get("status"));
            assertEquals("pass", me.get("status"));
            Map<String, Object> loginBody = (Map<String, Object>) Json.parse((String) ((Map<String, Object>) login.get("response")).get("body"));
            String token = (String) loginBody.get("token");
            assertTrue(token.startsWith("tok-"), "token captured");
            List<Object> meHeaders = (List<Object>) ((Map<String, Object>) me.get("request")).get("headers");
            assertEquals("Bearer " + token, ((Map<String, Object>) meHeaders.get(0)).get("value"));

            // parse error skips only the broken request
            assertEquals("pass", result(run, "broken.http#1").get("status"));
            Map<String, Object> broken = result(run, "broken.http#2");
            assertEquals("skipped", broken.get("status"));
            assertContains((String) broken.get("error"), "broken.http:8");

            Map<String, Object> missing = result(run, "missing-var.http#1");
            assertEquals("error", missing.get("status"));
            assertContains((String) missing.get("error"), "itemId");
            assertEquals(null, missing.get("response"));

            assertEquals("pass", result(run, "checks/expect-forms.http#1").get("status"));
            assertEquals(19, ((List<Object>) result(run, "checks/expect-forms.http#1").get("assertions")).size());

            // secrets: really sent (login passed), echoed back, and masked everywhere
            String html = TestSupport.read(report);
            for (String secret : List.of(TestSupport.PASSWORD, TestSupport.API_KEY)) {
                assertNotContains(json, secret);
                assertNotContains(html, secret);
                assertNotContains(r.output(), secret);
            }
            assertContains((String) ((Map<String, Object>) login.get("response")).get("body"), "\"receivedPassword\":\"***\"");
            assertContains((String) ((Map<String, Object>) login.get("request")).get("body"), "\"password\": \"***\"");
            Map<String, Object> echo = result(run, "checks/variables.http#2");
            assertContains((String) ((Map<String, Object>) echo.get("request")).get("url"), "key=***");
            assertContains((String) ((Map<String, Object>) echo.get("response")).get("body"), "\"x-api-key\":\"***\"");

            assertContains(html, "<!DOCTYPE html>");
            assertTrue(!html.matches("(?s).*(src|href)=\"(https?:)?//.*"), "report loads nothing external");
        } finally {
            api.stop(0);
        }
    }

    @Test
    public void smokeTagPasses() throws Exception {
        HttpServer api = TestSupport.startFakeApi();
        try {
            Path dir = TestSupport.copyExamples(api.getAddress().getPort());
            Result r = runJar("run", dir.toString(), "--env", "dev", "--tag", "smoke");
            assertEquals(0, r.exit(), "smoke run output:\n" + r.output());
            String json = TestSupport.read(runFiles(dir).get(0));
            assertContains(json, "\"scope\": \"태그: smoke\"");
            assertNotContains(json, "\"status\": \"fail\"");
            assertContains(json, "auth/login.http#2");
        } finally {
            api.stop(0);
        }
    }

    @Test
    public void usageErrorsExitTwo() throws Exception {
        Path dir = TestSupport.copyExamples(8089);
        assertEquals(2, runJar("run", dir.toString()).exit(), "run without --env");
        assertEquals(2, runJar("run", dir.toString(), "--env", "nope").exit(), "unknown env");
        assertEquals(2, runJar("frobnicate").exit(), "unknown command");
        assertEquals(2, runJar("run", dir.resolve("missing").toString(), "--env", "dev").exit(), "missing dir");
        assertEquals(2, runJar("serve", dir.toString(), "--port", "abc").exit(), "bad port");
        assertEquals(2, runJar("run", dir.toString(), "--env", "dev", "--bogus").exit(), "unknown option");
        assertEquals(0, runFiles(dir).size(), "usage errors write no run");
    }

    @Test
    public void warnsAboutSecretsTooShortToMask() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {}}");
        TestSupport.write(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"pin\": \"7\"}}");
        TestSupport.write(dir.resolve("a.http"), "### only skipped\nWEBSOCKET ws://127.0.0.1:1/\n");
        Result r = runJar("run", dir.toString(), "--env", "dev");
        assertContains(r.output(), "경고: ");
        assertContains(r.output(), "dev.pin");
    }

    @Test
    public void connectionErrorsExitOne() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {}}");
        TestSupport.write(dir.resolve("a.http"), "### down\nGET http://127.0.0.1:1/\n");
        assertEquals(1, runJar("run", dir.toString(), "--env", "dev", "--timeout", "2").exit(), "error exits 1");
        TestSupport.write(dir.resolve("a.http"), "### only skipped\nWEBSOCKET ws://127.0.0.1:1/\n");
        assertEquals(0, runJar("run", dir.toString(), "--env", "dev").exit(), "only skipped exits 0");
    }
}
