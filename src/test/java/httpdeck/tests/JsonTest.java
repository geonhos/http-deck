package httpdeck.tests;

import httpdeck.json.Json;
import httpdeck.json.JsonPath;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static httpdeck.testing.Check.contains;
import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.isTrue;
import static httpdeck.testing.Check.throwsA;

public class JsonTest {
    public void testParsesScalars() {
        eq(1L, Json.parse("1"));
        eq(-12L, Json.parse("-12"));
        eq(new BigDecimal("1.5"), Json.parse("1.5"));
        eq(new BigDecimal("1e3"), Json.parse("1e3"));
        eq(true, Json.parse("true"));
        eq(false, Json.parse(" false "));
        eq(null, Json.parse("null"));
        eq("a\"b\\c\n☃", Json.parse("\"a\\\"b\\\\c\\n\\u2603\""));
    }

    public void testParsesContainers() {
        Map<String, Object> m = Json.asMap(Json.parse("{\"a\": [1, {\"b\": null}], \"c\": \"한글\"}"));
        eq(List.of("a", "c"), List.copyOf(m.keySet()));
        List<Object> a = Json.asList(m.get("a"));
        eq(1L, a.get(0));
        isTrue(Json.asMap(a.get(1)).containsKey("b"), "null value key kept");
        eq("한글", m.get("c"));
    }

    public void testRejectsInvalid() {
        throwsA(Json.JsonException.class, () -> Json.parse("{"));
        throwsA(Json.JsonException.class, () -> Json.parse("[1,]"));
        throwsA(Json.JsonException.class, () -> Json.parse("01"));
        throwsA(Json.JsonException.class, () -> Json.parse("{\"a\":1} x"));
        throwsA(Json.JsonException.class, () -> Json.parse("'a'"));
        throwsA(Json.JsonException.class, () -> Json.parse(""));
    }

    public void testRoundTrip() {
        String src = "{\"s\":\"x\\ny\\\"\",\"n\":[1,2.5,-3],\"o\":{},\"l\":[],\"t\":true,\"z\":null}";
        eq(src, Json.stringify(Json.parse(src)));
        Object again = Json.parse(Json.pretty(Json.parse(src)));
        isTrue(Json.deepEquals(Json.parse(src), again), "pretty output parses to same value");
    }

    public void testEscapesControlCharacters() {
        eq("\"\\u0001\\t\"", Json.stringify("\u0001\t"));
    }

    public void testDeepEqualsComparesNumbersByValue() {
        isTrue(Json.deepEquals(10L, new BigDecimal("10.0")), "10 == 10.0");
        isTrue(!Json.deepEquals(10L, "10"), "number != string");
        isTrue(Json.deepEquals(Json.parse("[1,{\"a\":2}]"), Json.parse("[1.0,{\"a\":2}]")), "deep");
    }

    public void testJsonPathSubset() {
        Object doc = Json.parse("{\"items\":[{\"id\":10},{\"id\":11}],\"a b\":{\"c\":null},\"x\":{\"y\":\"z\"}}");
        eq(10L, JsonPath.parse("$.items[0].id").eval(doc).value());
        eq(11L, JsonPath.parse("$[\"items\"][1][\"id\"]").eval(doc).value());
        eq("z", JsonPath.parse("$.x.y").eval(doc).value());
        JsonPath.Found nul = JsonPath.parse("$['a b'].c").eval(doc);
        isTrue(nul.found() && nul.value() == null, "found JSON null");
        isTrue(!JsonPath.parse("$.items[5]").eval(doc).found(), "missing index");
        isTrue(!JsonPath.parse("$.nope.deeper").eval(doc).found(), "missing key");
        isTrue(JsonPath.parse("$").eval(doc).found(), "root");
    }

    public void testJsonPathRejectsUnsupported() {
        throwsA(IllegalArgumentException.class, () -> JsonPath.parse("items"));
        throwsA(IllegalArgumentException.class, () -> JsonPath.parse("$.items[*]"));
        throwsA(IllegalArgumentException.class, () -> JsonPath.parse("$..id"));
        throwsA(IllegalArgumentException.class, () -> JsonPath.parse("$.a["));
    }

    public void testDeepNestingIsRejectedNotStackOverflow() {
        Json.parse("[".repeat(Json.MAX_DEPTH) + "]".repeat(Json.MAX_DEPTH));
        Json.JsonException e = throwsA(Json.JsonException.class, () -> Json.parse("[".repeat(200_000)));
        contains(e.getMessage(), "중첩");
        throwsA(Json.JsonException.class, () -> Json.parse("{\"a\":".repeat(Json.MAX_DEPTH + 1) + "1" + "}".repeat(Json.MAX_DEPTH + 1)));
    }
}
