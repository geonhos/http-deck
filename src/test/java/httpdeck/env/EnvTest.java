package httpdeck.env;

import static httpdeck.testing.Assert.*;

import httpdeck.testing.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class EnvTest {
    static Path dir() throws Exception {
        Path d = Files.createTempDirectory("hdenv");
        Files.writeString(d.resolve("http-client.env.json"), """
                {"$shared": {"a": "shared-pub", "b": "shared-pub", "c": "shared-pub", "d": "shared-pub", "port": 8080},
                 "dev": {"a": "env-pub", "b": "env-pub", "c": "env-pub"},
                 "prod": {"a": "prod"}}
                """);
        Files.writeString(d.resolve("http-client.private.env.json"), """
                {"$shared": {"d": "shared-priv"},
                 "dev": {"a": "env-priv", "b": "env-priv", "password": "p@ss word&1"}}
                """);
        return d;
    }

    @Test
    public void namesAndPrecedence() throws Exception {
        Environments e = Environments.load(dir());
        eq(List.of("dev", "prod"), e.names());
        Map<String, String> captures = new HashMap<>(Map.of("a", "capture"));
        Resolver r = new Resolver(captures, Map.of("b", "file"), e, "dev");
        eq("capture file env-pub shared-priv 8080", r.resolve("{{a}} {{b}} {{c}} {{d}} {{port}}").real());
    }

    @Test
    public void secretsMaskedAndMissingReported() throws Exception {
        Environments e = Environments.load(dir());
        Resolver r = new Resolver(Map.of(), Map.of("auth", "Basic {{password}}"), e, "dev");
        Resolver.Resolved res = r.resolve("{{auth}} / {{ nope }} / {{a}}");
        eq("Basic p@ss word&1 / {{ nope }} / env-priv", res.real());
        eq("Basic *** / {{ nope }} / ***", res.masked());
        eq(java.util.Set.of("nope"), res.missing());
    }

    @Test
    public void dynamicVars() throws Exception {
        Resolver r = new Resolver(Map.of(), Map.of(), Environments.load(Files.createTempDirectory("x")), null);
        String s = r.resolve("{{$uuid}}|{{$timestamp}}|{{$randomInt}}").real();
        String[] parts = s.split("\\|");
        eq(36, parts[0].length());
        isTrue(Long.parseLong(parts[1]) > 1_600_000_000L, "timestamp");
        Integer.parseInt(parts[2]);
        eq(java.util.Set.of("$nope"), r.resolve("{{$nope}}").missing());
    }

    @Test
    public void maskerCoversEncodings() throws Exception {
        Environments e = Environments.load(dir());
        Masker m = e.masker();
        eq("x=*** y=*** z=***", m.mask("x=p@ss word&1 y=p%40ss+word%261 z=p%40ss%20word%261"));
        eq("{\"pw\":\"***\"}", m.mask("{\"pw\":\"p@ss word&1\"}"));
    }

    @Test
    public void noEnvFiles() throws Exception {
        Environments e = Environments.load(Files.createTempDirectory("none"));
        eq(List.of(), e.names());
        isFalse(e.hasFiles(), "no files");
    }
}
