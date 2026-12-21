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
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    private static final String WHO_HTTP = "@who = file\n\n### who\n# @tag pfonly\nGET {{baseUrl}}/echo?who={{who}}\n";

    /** A copy of examples/ with pf/who.http and a profiles file. */
    private static Path profileDir(int port) throws IOException {
        Path dir = TestSupport.copyExamples(port);
        TestSupport.write(dir.resolve("pf/who.http"), WHO_HTTP);
        TestSupport.write(dir.resolve("httpdeck.profiles.json"), """
                {
                  "plain": {"env": "dev", "include": ["pf/"]},
                  "withvars": {"env": "dev", "include": ["pf"], "vars": {"who": "profile"}},
                  "staging": {"env": "staging", "include": ["pf/who.http"], "vars": {"who": "profile"}},
                  "mixed": {"env": "dev", "include": ["pf/", "auth/"], "exclude": ["auth/login.http"]},
                  "login": {"env": "dev", "include": ["pf/", "auth/"]},
                  "noenv": {"include": ["pf/"]}
                }
                """);
        return dir;
    }

    /** The run record written since the previous call for this dir (file names within one second are not ordered). */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> lastRun(Path dir) throws IOException {
        List<Path> fresh = new ArrayList<>(runFiles(dir));
        fresh.removeAll(SEEN_RUNS.computeIfAbsent(dir, d -> new HashSet<>()));
        assertEquals(1, fresh.size(), "exactly one new run record");
        SEEN_RUNS.get(dir).add(fresh.get(0));
        return (Map<String, Object>) Json.parse(TestSupport.read(fresh.get(0)));
    }

    private static final Map<Path, Set<Path>> SEEN_RUNS = new HashMap<>();

    @SuppressWarnings("unchecked")
    private static String sentUrl(Map<String, Object> run, String requestId) {
        return (String) ((Map<String, Object>) result(run, requestId).get("request")).get("url");
    }

    @Test
    public void profileScopeEnvAndVariablePrecedence() throws Exception {
        HttpServer api = TestSupport.startFakeApi();
        try {
            Path dir = profileDir(api.getAddress().getPort());
            String who = "pf/who.http#1";

            // file variable only; env comes from the profile
            Result r = runJar("run", dir.toString(), "--profile", "plain");
            assertEquals(0, r.exit(), r.output());
            Map<String, Object> run = lastRun(dir);
            assertEquals("dev", run.get("env"));
            assertEquals("프로필: plain", run.get("scope"));
            assertEquals("plain", run.get("profile"));
            assertEquals(1, ((List<?>) run.get("results")).size(), "only the profile scope ran");
            assertContains(sentUrl(run, who), "who=file");

            // profile vars beat file variables
            assertEquals(0, runJar("run", dir.toString(), "--profile", "withvars").exit());
            assertContains(sentUrl(lastRun(dir), who), "who=profile");

            // --var beats profile vars
            assertEquals(0, runJar("run", dir.toString(), "--profile", "withvars", "--var", "who=cli").exit());
            Map<String, Object> varRun = lastRun(dir);
            assertContains(sentUrl(varRun, who), "who=cli");
            assertEquals(List.of("who"), varRun.get("overrideNames"));

            // --env beats the profile's env (staging would not connect)
            assertEquals(0, runJar("run", dir.toString(), "--profile", "staging", "--env", "dev").exit());
            assertEquals("dev", lastRun(dir).get("env"));

            // --var without a profile, an empty value, and "=" inside a value
            assertEquals(0, runJar("run", dir.toString(), "--env", "dev", "--tag", "pfonly", "--var", "who=a=b").exit());
            Map<String, Object> noProfile = lastRun(dir);
            assertContains(sentUrl(noProfile, who), "who=a=b");
            assertEquals("태그: pfonly", noProfile.get("scope"));
            assertEquals(null, noProfile.get("profile"));
            assertEquals(0, runJar("run", dir.toString(), "--env", "dev", "--tag", "pfonly", "--var", "who=").exit());
            assertTrue(sentUrl(lastRun(dir), who).endsWith("who="), "empty --var value");
        } finally {
            api.stop(0);
        }
    }

    @Test
    public void tagNarrowsWithinProfileScope() throws Exception {
        HttpServer api = TestSupport.startFakeApi();
        try {
            Path dir = profileDir(api.getAddress().getPort());
            // smoke requests live in auth/, which "plain" does not include: nothing runs
            Result none = runJar("run", dir.toString(), "--profile", "plain", "--tag", "smoke");
            assertEquals(0, none.exit(), none.output());
            assertContains(none.output(), "실행할 요청이 없습니다");
            assertEquals(0, runFiles(dir).size(), "empty selection writes no run");

            // login.http is excluded, so smoke within "mixed" is empty as well
            assertEquals(0, runJar("run", dir.toString(), "--profile", "mixed", "--tag", "smoke").exit());
            assertEquals(0, runFiles(dir).size());

            // AND with the profile scope; tags among themselves are OR
            assertEquals(0, runJar("run", dir.toString(), "--profile", "login", "--tag", "smoke").exit());
            Map<String, Object> run = lastRun(dir);
            assertEquals("프로필: login · 태그: smoke", run.get("scope"));
            List<String> ids = ((List<?>) run.get("results")).stream()
                    .map(o -> (String) ((Map<?, ?>) o).get("requestId")).toList();
            assertEquals(List.of("auth/login.http#1", "auth/login.http#2"), ids);
            assertEquals(0, runJar("run", dir.toString(), "--profile", "login", "--tag", "smoke", "--tag", "pfonly").exit());
            assertEquals(3, ((List<?>) lastRun(dir).get("results")).size());
        } finally {
            api.stop(0);
        }
    }

    @Test
    public void profileAndVarErrorsExitTwoWithoutRunning() throws Exception {
        Path dir = profileDir(8089);
        Result unknown = runJar("run", dir.toString(), "--profile", "nope");
        assertEquals(2, unknown.exit());
        for (String name : List.of("plain", "withvars", "mixed")) {
            assertContains(unknown.output(), name);
        }
        assertEquals(2, runJar("run", dir.toString(), "--profile", "noenv").exit(), "no env anywhere");
        assertEquals(2, runJar("run", dir.toString(), "--profile", "plain", "--env", "nope").exit(), "unknown env");
        for (String bad : List.of("novalue", "=x", "")) {
            assertEquals(2, runJar("run", dir.toString(), "--env", "dev", "--var", bad).exit(), "--var " + bad);
        }
        assertEquals(2, runJar("run", dir.toString(), "--env", "dev", "--var").exit(), "--var without value");
        assertEquals(2, runJar("serve", dir.toString(), "--profile", "plain").exit(), "--profile on serve");
        assertEquals(2, runJar("serve", dir.toString(), "--var", "a=b").exit(), "--var on serve");

        Path noFile = TestSupport.copyExamples(8089);
        Result r = runJar("run", noFile.toString(), "--profile", "x", "--env", "dev");
        assertEquals(2, r.exit());
        assertContains(r.output(), "없음");

        for (String json : List.of("{bad", "{\"p\": {\"vars\": {\"n\": 1}}}", "{\"p\": {\"include\": [\"/abs/\"]}}",
                "{\"p\": {\"include\": [\"../x/\"]}}", "{\"p\": {\"include\": [\"typo/\"]}}")) {
            TestSupport.write(noFile.resolve("httpdeck.profiles.json"), json);
            Result e = runJar("run", noFile.toString(), "--profile", "p", "--env", "dev");
            assertEquals(2, e.exit(), json + "\n" + e.output());
            assertContains(e.output(), "httpdeck.profiles.json: ");
        }
        assertEquals(0, runFiles(dir).size());
        assertEquals(0, runFiles(noFile).size());
    }
}
