package httpdeck.env;

import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertFalse;
import static httpdeck.testing.Assert.assertTrue;

public class VariablesTest {
    private Environments sampleEnvs() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.env.json"), """
                {"$shared": {"a": "shared", "b": "shared", "c": "shared", "d": "shared", "e": "shared", "n": 5},
                 "dev": {"a": "public", "b": "public", "c": "public", "d": "public"},
                 "prod": {"x": "1"}}
                """);
        TestSupport.write(dir.resolve("http-client.private.env.json"), """
                {"dev": {"a": "private", "b": "private", "c": "private", "pw": "p@ss word"}}
                """);
        return Environments.load(dir);
    }

    @Test
    public void warnsAboutPrivateValuesTooShortToMask() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.private.env.json"), """
                {"dev": {"pin": "7", "flag": "true", "port": "8080", "pw": "long-secret"}, "$shared": {"k": "ab"}}
                """);
        Environments envs = Environments.load(dir);
        assertEquals(1, envs.warnings().size());
        String w = envs.warnings().get(0);
        for (String name : List.of("dev.pin", "dev.flag", "$shared.k")) {
            assertTrue(w.contains(name), "warning names " + name + ": " + w);
        }
        assertFalse(w.contains("long-secret") || w.contains("dev.pw") || w.contains("dev.port"), "no values, no maskable names: " + w);
        assertEquals("{\"pin\":7,\"pw\":\"***\"}", envs.masker().mask("{\"pin\":7,\"pw\":\"long-secret\"}"));
        assertEquals("port=***&x=18080", envs.masker().mask("port=8080&x=18080"));
        assertEquals(List.of(), sampleEnvs().warnings());
    }

    @Test
    public void priorityCaptureFilePrivatePublicShared() throws Exception {
        Variables v = sampleEnvs().variables("dev", Map.of("a", "file", "b", "file"), Map.of("a", "capture"));
        assertEquals("capture", v.lookup("a"));
        assertEquals("file", v.lookup("b"));
        assertEquals("private", v.lookup("c"));
        assertEquals("public", v.lookup("d"));
        assertEquals("shared", v.lookup("e"));
        assertEquals("5", v.lookup("n"));
        assertEquals(null, v.lookup("zzz"));
    }

    @Test
    public void overridesBeatFileVarsAndEnvButNotCaptures() throws Exception {
        Variables v = sampleEnvs().variables("dev", Map.of("a", "override", "b", "override", "c", "override"),
                Map.of("b", "file", "c", "file", "d", "file"), Map.of("a", "capture"));
        assertEquals("capture", v.lookup("a"));
        assertEquals("override", v.lookup("b"));
        assertEquals("override", v.lookup("c"));
        assertEquals("file", v.lookup("d"));
        assertEquals("shared", v.lookup("e"));
    }

    @Test
    public void publicEnvBeatsPrivateShared() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {\"k\": \"pd\"}, \"$shared\": {\"j\": \"us\"}}");
        TestSupport.write(dir.resolve("http-client.private.env.json"), "{\"$shared\": {\"k\": \"ps\", \"j\": \"ps\"}}");
        Variables v = Environments.load(dir).variables("dev", Map.of(), Map.of());
        assertEquals("pd", v.lookup("k"));
        assertEquals("ps", v.lookup("j"));
    }

    @Test
    public void envNamesAndFlags() throws Exception {
        Environments e = sampleEnvs();
        assertEquals(List.of("dev", "prod"), e.names());
        assertTrue(e.hasPublicFile() && e.hasPrivateFile(), "both files");
        assertFalse(e.has("$shared"), "$shared is not an env");
        Environments none = Environments.load(TestSupport.tempDir());
        assertEquals(List.of(), none.names());
        assertFalse(none.hasPublicFile(), "no public file");
    }

    @Test
    public void substitutesAndKeepsMissingLiteral() {
        Variables v = new Variables(List.of(Map.of("host", "h", "path", "/p/{{id}}", "id", "7")));
        Variables.Result r = v.substitute("http://{{ host }}{{path}}?t={{token}}&u={{missing}}");
        assertEquals("http://h/p/7?t={{token}}&u={{missing}}", r.text());
        assertEquals(Set.of("token", "missing"), r.missing());
    }

    @Test
    public void dynamicVariables() {
        Variables v = new Variables(List.of());
        Variables.Result r = v.substitute("{{$uuid}} {{$timestamp}} {{$randomInt}}");
        assertTrue(r.missing().isEmpty(), "dynamic vars resolved");
        String[] parts = r.text().split(" ");
        assertTrue(parts[0].matches("[0-9a-f-]{36}"), "uuid: " + parts[0]);
        assertTrue(Math.abs(Long.parseLong(parts[1]) - System.currentTimeMillis() / 1000) < 5, "timestamp");
        int n = Integer.parseInt(parts[2]);
        assertTrue(n >= 0 && n < 1000, "randomInt");
        assertEquals(Set.of("$auth.token"), v.substitute("{{$auth.token}}").missing());
    }

    @Test
    public void selfReferenceDoesNotLoopForever() {
        Variables v = new Variables(List.of(Map.of("a", "x{{a}}")));
        Variables.Result r = v.substitute("{{a}}");
        assertEquals(Set.of("a (순환 참조)"), r.missing());
    }

    @Test
    public void mutualAndIndirectCyclesAreReported() {
        Variables v = new Variables(List.of(Map.of("a", "{{b}}", "b", "{{a}}", "base", "{{base}}/v1", "ok", "{{id}}", "id", "7")));
        assertFalse(v.substitute("{{a}}").missing().isEmpty(), "a<->b cycle");
        assertEquals(Set.of("base (순환 참조)"), v.substitute("x {{base}}").missing());
        Variables.Result fine = v.substitute("{{ok}}-{{ok}}");
        assertEquals("7-7", fine.text());
        assertTrue(fine.missing().isEmpty(), "repeated non-cyclic reference is fine");
    }

    @Test
    public void capturedValuesAreLiteral() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"apiKey\": \"sk-secret-value\"}}");
        Variables v = Environments.load(dir).variables("dev", Map.of(), Map.of("t", "{{apiKey}}", "u", "{{nope"));
        Variables.Result r = v.substitute("a={{t}} b={{u}}");
        assertEquals("a={{apiKey}} b={{nope", r.text());
        assertTrue(r.missing().isEmpty(), "no false missing: " + r.missing());
        assertEquals("{{apiKey}}", v.lookup("t"));
    }

    @Test
    public void referencedNamesSkipsDynamic() {
        assertEquals(List.of("a", "b"), Variables.referencedNames("{{a}}/{{$uuid}}/{{ b }}/{{a}}"));
    }

    @Test
    public void privateValuesAreSecrets() throws Exception {
        Masker m = sampleEnvs().masker();
        assertEquals("pw=*** q=*** j=***", m.mask("pw=p@ss word q=p%40ss+word j=p@ss word"));
        assertEquals("x=public", m.mask("x=public"));
    }
}
