package httpdeck.json;

import httpdeck.testing.Test;

import java.util.List;
import java.util.Map;

import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertFalse;
import static httpdeck.testing.Assert.assertThrows;
import static httpdeck.testing.Assert.assertTrue;

public class JsonTest {
    @Test
    public void parsesPrimitives() {
        assertEquals(1L, Json.parse("1"));
        assertEquals(-2.5, Json.parse("-2.5"));
        assertEquals(1000.0, Json.parse("1e3"));
        assertEquals("a", Json.parse("\"a\""));
        assertEquals(true, Json.parse("true"));
        assertEquals(false, Json.parse(" false "));
        assertEquals(null, Json.parse("null"));
        assertEquals(new java.math.BigInteger("123456789012345678901234567890"), Json.parse("123456789012345678901234567890"));
    }

    @Test
    public void parsesNestedStructuresInOrder() {
        Object v = Json.parse("{\"b\": [1, {\"c\": null}], \"a\": {}}");
        Map<?, ?> m = (Map<?, ?>) v;
        assertEquals(List.of("b", "a"), List.copyOf(m.keySet()));
        List<?> b = (List<?>) m.get("b");
        assertEquals(1L, b.get(0));
        assertTrue(((Map<?, ?>) b.get(1)).containsKey("c"), "null value keeps its key");
    }

    @Test
    public void parsesEscapes() {
        assertEquals("a\"b\\c/\n\t\u00e9\uD83D\uDE00", Json.parse("\"a\\\"b\\\\c\\/\\n\\t\\u00e9\\ud83d\\ude00\""));
        assertEquals("한글", Json.parse("\"한글\""));
    }

    @Test
    public void rejectsInvalidJson() {
        for (String bad : List.of("", "{", "[1,]", "{\"a\" 1}", "tru", "01", "1.", "\"abc", "{} x", "'a'", "\"\\x\"", "[1 2]")) {
            assertThrows(JsonException.class, () -> Json.parse(bad));
        }
    }

    @Test
    public void rejectsTooDeepNesting() {
        assertThrows(JsonException.class, () -> Json.parse("[".repeat(100_000)));
        assertThrows(JsonException.class, () -> Json.parse("{\"a\":".repeat(100_000)));
        assertThrows(JsonException.class, () -> Json.parse("[".repeat(513) + "]".repeat(513)));
        assertTrue(Json.parse("[".repeat(512) + "]".repeat(512)) instanceof List<?>, "512 levels still parse");
    }

    @Test
    public void writesCompactAndRoundTrips() {
        Map<String, Object> m = Json.obj("s", "x\"y\n", "n", 3L, "d", 1.5, "b", true, "z", null, "l", List.of(1L, "two"));
        String text = Json.write(m);
        assertEquals("{\"s\":\"x\\\"y\\n\",\"n\":3,\"d\":1.5,\"b\":true,\"z\":null,\"l\":[1,\"two\"]}", text);
        assertEquals(m, Json.parse(text));
        assertEquals(m, Json.parse(Json.pretty(m)));
    }

    @Test
    public void prettyIndents() {
        assertEquals("{\n  \"a\": [\n    1\n  ],\n  \"e\": {}\n}", Json.pretty(Json.obj("a", List.of(1L), "e", Map.of())));
    }

    @Test
    public void writesControlCharactersEscaped() {
        assertEquals("\"\\u0001\"", Json.write("\u0001"));
    }

    @Test
    public void valueEqualsComparesNumbersNumerically() {
        assertTrue(Json.valueEquals(10L, 10.0), "10 == 10.0");
        assertTrue(Json.valueEquals(Json.parse("{\"a\":[1,2]}"), Json.parse("{\"a\":[1.0,2]}")), "deep");
        assertFalse(Json.valueEquals("10", 10L), "string vs number");
        assertFalse(Json.valueEquals(null, false), "null vs false");
    }

    @Test
    public void jsonPathSubset() {
        Object doc = Json.parse("{\"items\":[{\"id\":10,\"na me\":\"x\"}],\"a-b\":{\"c\":null}}");
        assertEquals(doc, JsonPath.parse("$").eval(doc));
        assertEquals(10L, JsonPath.parse("$.items[0].id").eval(doc));
        assertEquals("x", JsonPath.parse("$.items[0][\"na me\"]").eval(doc));
        assertEquals("x", JsonPath.parse("$['items'][0]['na me']").eval(doc));
        assertEquals(null, JsonPath.parse("$.a-b.c").eval(doc));
        assertEquals(JsonPath.MISSING, JsonPath.parse("$.items[1]").eval(doc));
        assertEquals(JsonPath.MISSING, JsonPath.parse("$.nope.deeper").eval(doc));
        assertEquals(JsonPath.MISSING, JsonPath.parse("$.items.id").eval(doc));
    }

    @Test
    public void jsonPathRejectsUnsupportedSyntax() {
        for (String bad : List.of("items", "$.", "$..a", "$[*]", "$[-1]", "$[\"a\"", "$.a[0")) {
            assertThrows(JsonException.class, () -> JsonPath.parse(bad));
        }
    }
}
