package httpdeck.json;

import static httpdeck.testing.Assert.*;

import httpdeck.testing.Test;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public class JsonTest {
    @Test
    public void roundTripNested() {
        String src = "{\"a\":[1,2,{\"b\":null}],\"c\":\"x\\\"y\",\"d\":true,\"e\":-1.5e2}";
        Object v = Json.parse(src);
        eq(src.replace("-1.5e2", "-150"), Json.write(v));
    }

    @Test
    public void unicodeEscapes() {
        eq("é한", Json.parse("\"\\u00e9한\""));
        eq("\"\\n\\t\\u0001\"", Json.write("\n\t\u0001"));
    }

    @Test
    public void numberTypes() {
        eq(10L, Json.parse("10"));
        eq(new BigDecimal("1.5"), Json.parse("1.5"));
    }

    @Test
    public void invalidThrows() {
        isTrue(throwsAny(() -> Json.parse("{\"a\":}")) instanceof Json.JsonException, "bad value");
        isTrue(throwsAny(() -> Json.parse("[1,2")) instanceof Json.JsonException, "unterminated");
        isTrue(throwsAny(() -> Json.parse("1 2")) instanceof Json.JsonException, "trailing");
    }

    @Test
    public void prettyPrints() {
        eq("{\n  \"a\": [\n    1\n  ]\n}", Json.pretty(Map.of("a", List.of(1))));
    }

    @Test
    public void jsonPath() {
        Object root = Json.parse("{\"items\":[{\"id\":10}],\"a b\":1,\"n\":null}");
        eq(10L, JsonPath.eval(root, "$.items[0].id").value());
        eq(1L, JsonPath.eval(root, "$[\"a b\"]").value());
        isFalse(JsonPath.eval(root, "$.missing").found(), "missing");
        isFalse(JsonPath.eval(root, "$.items[5]").found(), "out of range");
        isTrue(JsonPath.eval(root, "$.n").found(), "null is found");
        eq(root, JsonPath.eval(root, "$").value());
        isTrue(throwsAny(() -> JsonPath.validate("items")) instanceof IllegalArgumentException, "no $");
        isTrue(throwsAny(() -> JsonPath.validate("$.a[x]")) instanceof IllegalArgumentException, "bad index");
    }

    @Test
    public void rejectsInvalidEscapesAndNumbers() {
        for (String bad : new String[] {"\"\\u+041\"", "\"\\u00g1\"", "01", "-", "1.", ".5", "1e", "1-2", "--1", "1.2.3"}) {
            isTrue(throwsAny(() -> Json.parse(bad)) instanceof Json.JsonException, bad);
        }
        eq(-0L, Json.parse("-0"));
        eq(new java.math.BigDecimal("1.5E+3"), Json.parse("1.5e+3"));
        eq("A", Json.parse("\"\\u0041\""));
    }

    @Test
    public void deepNestingIsAnErrorNotACrash() {
        isTrue(throwsAny(() -> Json.parse("[".repeat(200_000))) instanceof Json.JsonException, "deep array");
        isTrue(throwsAny(() -> Json.parse("{\"a\":".repeat(100_000))) instanceof Json.JsonException, "deep object");
        eq(1, ((List<?>) Json.parse("[".repeat(100) + "]".repeat(100))).size());
    }
}
