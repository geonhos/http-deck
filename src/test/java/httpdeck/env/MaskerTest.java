package httpdeck.env;

import httpdeck.json.Json;
import httpdeck.testing.Test;

import java.util.Arrays;
import java.util.List;

import static httpdeck.testing.Assert.assertEquals;

public class MaskerTest {
    @Test
    public void masksEveryOccurrence() {
        Masker m = new Masker(List.of("S3CRET-deck-pw-7731"));
        assertEquals("a *** b ***", m.mask("a S3CRET-deck-pw-7731 b S3CRET-deck-pw-7731"));
    }

    @Test
    public void masksEncodedForms() {
        Masker m = new Masker(List.of("a b&c\"d"));
        assertEquals("q=***", m.mask("q=a+b%26c%22d"));
        assertEquals("q=***", m.mask("q=a%20b%26c%22d"));
        assertEquals("{\"p\":\"***\"}", m.mask("{\"p\":\"a b&c\\\"d\"}"));
    }

    @Test
    public void longestFirstAndBlankIgnored() {
        Masker m = new Masker(Arrays.asList("abcd", "abcdefg", "", "  ", null));
        assertEquals("*** ***", m.mask("abcdefg abcd"));
        assertEquals("plain text", m.mask("plain text"));
        assertEquals(null, m.mask(null));
    }

    @Test
    public void masksEscapedForms() {
        Masker m = new Masker(List.of("a/b-secret", "pässwörd"));
        assertEquals("{\"p\":\"***\"}", m.mask("{\"p\":\"a\\/b-secret\"}"));
        assertEquals("{\"p\":\"***\"}", m.mask("{\"p\":\"p\\u00e4ssw\\u00f6rd\"}"));
        assertEquals("{\"p\":\"***\"}", m.mask("{\"p\":\"p\\u00E4ssw\\u00F6rd\"}"));
        assertEquals("{\"p\":\"***\"}", m.mask("{\"p\":\"\\u0061\\u002f\\u0062\\u002d\\u0073\\u0065\\u0063\\u0072\\u0065\\u0074\"}"));
        assertEquals("{\"p\":\"***\"}", m.mask("{\"p\":\"\\u0061\\u002F\\u0062\\u002D\\u0073\\u0065\\u0063\\u0072\\u0065\\u0074\"}"));
        assertEquals("q=***&r=***", m.mask("q=a%2fb-secret&r=p%c3%a4ssw%c3%b6rd"));
    }

    @Test
    public void maskBodyMasksDecodedJsonStrings() {
        Masker m = new Masker(List.of("a/b-secret", "pässwörd"));
        String body = m.maskBody("{\"a\\/b-sec\\u0072et\": [\"x a\\/b-sec\\u0072et\", 1, null], \"p\": \"p\\u00e4ssw\\u00F6rd\"}");
        assertEquals("{\"***\":[\"x ***\",1,null],\"p\":\"***\"}", body);
        assertEquals("{\"ok\": 1}", m.maskBody("{\"ok\": 1}"));
        assertEquals("not json ***", m.maskBody("not json a/b-secret"));
    }

    /** Go's encoding/json escapes only {@code & < >}; .NET's System.Text.Json also {@code + '}. */
    @Test
    public void masksPartialUnicodeEscapes() {
        Masker m = new Masker(List.of("p&ss+w'rd", "a<b>c"));
        assertEquals("{\"t\":\"***\"}", m.mask("{\"t\":\"p\\u0026ss+w'rd\"}"));
        assertEquals("{\"t\":\"***\"}", m.mask("{\"t\":\"a\\u003cb\\u003ec\"}"));
        assertEquals("{\"t\":\"***\"}", m.mask("{\"t\":\"p\\u0026ss\\u002Bw\\u0027rd\"}"));
        assertEquals("{\"t\":\"***\"}", m.mask("{\"t\":\"a\\u003Cb\\u003Ec\"}"));
    }

    @Test
    public void masksAnyMixOfEscapedAndLiteralChars() {
        Masker m = new Masker(List.of("p&ss+w'rd", "a/b\"c"));
        assertEquals("x *** y", m.mask("x p&ss\\u002bw\\u0027rd y"));
        assertEquals("***,***", m.mask("\\u0070&ss+w'r\\u0064,p\\u0026s\\u0073+w'rd"));
        assertEquals("[\"***\",\"***\"]", m.mask("[\"a\\/b\\u0022c\",\"a\\u002fb\\\"c\"]"));
        assertEquals("p\\u0026ss+w'r", m.mask("p\\u0026ss+w'r"));
    }

    @Test
    public void maskBodyMasksTopLevelJsonValues() {
        Masker m = new Masker(List.of("p&ss+w'rd"));
        assertEquals("\"***\"", m.maskBody("\"p&ss+w'rd\""));
        assertEquals("\"***\"", m.maskBody(" \"p\\u0026ss\\u002bw\\u0027rd\"\n"));
        assertEquals("\"***\"", m.maskBody("\"p\\\\u0026ss+w'rd\""));
        assertEquals("42", m.maskBody("42"));
        assertEquals("null", m.maskBody("null"));
    }

    /** Short and true/false/null secrets would corrupt bodies such as {@code {"id":1}}, so they are not masked. */
    @Test
    public void shortAndLiteralLikeSecretsAreNotNeedles() {
        Masker m = new Masker(List.of("1", "10", "abc", "true", "null", "S3CRET-x"));
        String body = "{\"id\":1,\"count\":10,\"ok\":true,\"z\":null,\"s\":\"abc\"}";
        assertEquals(body, m.mask(body));
        assertEquals(body, m.maskBody(body));
        assertEquals("{\"p\":\"***\",\"id\":1}", m.maskBody("{\"p\":\"S3CRET-x\",\"id\":1}"));
        assertEquals(List.of(false, false, true, false, false, true, true),
                List.of("1", "abc", "12345", "false", "null", "abcd", "a1234").stream().map(Masker::maskable).toList());
    }

    /** A digit-only secret (PIN, OTP, account number) is masked only where no digit sits on either side. */
    @Test
    public void digitOnlySecretsAreMaskedOnDigitBoundaries() {
        Masker m = new Masker(List.of("482913"));
        String body = m.maskBody("{\"pin\":\"482913\",\"n\":482913,\"ts\":1734820482913}");
        assertEquals("{\"pin\":\"***\",\"n\":\"***\",\"ts\":1734820482913}", body);
        Json.parse(body);
        assertEquals("{\"n\":\"***\",\"m\":\"***\"}", m.maskBody("{\"n\": -482913, \"m\": 482913.0}"));
        assertEquals("pin=***&x=1", m.mask("pin=482913&x=1"));
        assertEquals("pin=***", m.mask("pin=482913"));
        assertEquals("1734820482913 4829130", m.mask("1734820482913 4829130"));
        assertEquals("not json ***", m.maskBody("not json 482913"));
    }

    @Test
    public void noneLeavesTextAlone() {
        assertEquals("S3CRET", Masker.NONE.mask("S3CRET"));
    }
}
