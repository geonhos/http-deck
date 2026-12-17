package httpdeck.tests;

import httpdeck.env.EnvConfig;
import httpdeck.env.Resolver;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.isTrue;

public class ResolverTest {
    private static final EnvConfig ENV = EnvConfig.of("""
            {"$shared": {"a": "shared-a", "b": "shared-b", "c": "shared-c", "d": "shared-d", "n": 5},
             "dev": {"a": "pub-a", "b": "pub-b", "c": "pub-c"},
             "prod": {"a": "prod-a"}}
            """, """
            {"dev": {"a": "secret-a", "b": "secret-b"}, "$shared": {"token2": "shared-secret"}}
            """);

    public void testPriorityOrder() {
        Map<String, String> captures = Map.of("a", "cap-a");
        Map<String, String> fileVars = Map.of("a", "file-a", "b", "file-b");
        Resolver r = new Resolver(captures, fileVars, ENV.vars("dev"));
        eq("cap-a file-b pub-c shared-d 5", r.resolve("{{a}} {{b}} {{c}} {{d}} {{n}}").actual());
        Resolver r2 = new Resolver(Map.of(), Map.of(), ENV.vars("dev"));
        eq("secret-a secret-b pub-c shared-d", r2.resolve("{{a}} {{b}} {{c}} {{ d }}").actual());
    }

    public void testSecretsMaskedOnlyInMaskedText() {
        Resolver r = new Resolver(Map.of(), Map.of("auth", "Basic {{b}}"), ENV.vars("dev"));
        Resolver.Result res = r.resolve("x={{a}}&h={{auth}}&t={{token2}}&c={{c}}");
        eq("x=secret-a&h=Basic secret-b&t=shared-secret&c=pub-c", res.actual());
        eq("x=***&h=Basic ***&t=***&c=pub-c", res.masked());
    }

    public void testMissingVariablesReported() {
        Resolver r = new Resolver(Map.of(), Map.of("loop", "{{loop}}"), ENV.vars("prod"));
        Resolver.Result res = r.resolve("{{a}} {{zzz}} {{loop}} {{$nope}}");
        eq(Set.of("zzz", "loop", "$nope"), res.missing());
        eq("prod-a {{zzz}} {{loop}} {{$nope}}", res.actual());
    }

    public void testDynamicVariables() {
        Resolver r = new Resolver(Map.of(), Map.of(), Map.of());
        Resolver.Result res = r.resolve("{{$uuid}}|{{$timestamp}}|{{$randomInt}}");
        String[] parts = res.actual().split("\\|");
        isTrue(parts[0].matches("[0-9a-f-]{36}"), "uuid: " + parts[0]);
        long ts = Long.parseLong(parts[1]);
        isTrue(Math.abs(ts - System.currentTimeMillis() / 1000) < 5, "timestamp seconds");
        int n = Integer.parseInt(parts[2]);
        isTrue(n >= 0 && n < 1000, "randomInt range");
        eq(res.actual(), res.masked());
        isTrue(res.missing().isEmpty(), "none missing");
    }

    public void testEnvNamesAndReferenced() {
        eq(List.of("dev", "prod"), ENV.names());
        eq(Set.of("a", "b"), Resolver.referenced("{{a}}/{{ b }}/{{$uuid}}"));
    }
}
