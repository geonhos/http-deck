package httpdeck.tests;

import httpdeck.env.EnvConfig;
import httpdeck.env.Masker;

import java.util.List;

import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.notContains;

public class MaskingTest {
    public void testMasksAllForms() {
        Masker m = new Masker(List.of("p@ss word/1", "key-123"));
        eq("a=*** b=*** c=*** d=***", m.mask("a=p@ss word/1 b=p%40ss+word%2F1 c=p%40ss%20word%2F1 d=key-123"));
        eq(null, m.mask(null));
    }

    public void testLongerSecretsFirst() {
        Masker m = new Masker(List.of("abc", "abcdef"));
        eq("x***y", m.mask("xabcdefy"));
    }

    public void testJsonEscapedSecret() {
        Masker m = new Masker(List.of("a\"b"));
        eq("{\"p\":\"***\"}", m.mask("{\"p\":\"a\\\"b\"}"));
    }

    public void testPrivateValuesFromEveryEnvironment() {
        EnvConfig env = EnvConfig.of("{\"dev\":{\"u\":\"public\"}}",
                "{\"dev\":{\"p\":\"dev-secret\"},\"prod\":{\"p\":\"prod-secret\",\"n\":12345},\"$shared\":{\"s\":\"shared-secret\"}}");
        Masker m = new Masker(env.allSecretValues());
        String out = m.mask("dev-secret prod-secret shared-secret 12345 public");
        notContains(out, "secret");
        notContains(out, "12345");
        eq("*** *** *** *** public", out);
    }

    public void testEmptySecretIgnored() {
        Masker m = new Masker(List.of(""));
        eq("abc", m.mask("abc"));
    }
}
