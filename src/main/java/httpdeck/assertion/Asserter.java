package httpdeck.assertion;

import httpdeck.json.Json;
import httpdeck.json.JsonException;
import httpdeck.json.JsonPath;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Evaluates expectations against one response. */
public final class Asserter {
    public static final String NONE = "(없음)";
    private static final String NOT_JSON = "(JSON 아님)";

    private final ResponseData response;
    private Object json;
    private boolean jsonParsed;
    private boolean jsonValid;

    public Asserter(ResponseData response) {
        this.response = response;
    }

    /** Parsed JSON body, or {@link JsonPath#MISSING} if the body is not JSON. */
    public Object json() {
        if (!jsonParsed) {
            jsonParsed = true;
            try {
                json = Json.parse(response.body());
                jsonValid = true;
            } catch (JsonException e) {
                json = JsonPath.MISSING;
            }
        }
        return json;
    }

    public AssertionResult evaluate(Expectation e) {
        return switch (e.kind()) {
            case STATUS -> status(e);
            case HEADER -> header(e);
            case JSON -> json(e);
            case BODY -> {
                String expected = (String) e.value();
                yield result(e, response.body().contains(expected), "contains " + Json.quote(expected), response.body());
            }
            case TIME -> {
                long limit = (Long) e.value();
                boolean ok = e.op().equals("<") ? response.timeMs() < limit : response.timeMs() <= limit;
                yield result(e, ok, e.op() + " " + limit, String.valueOf(response.timeMs()));
            }
        };
    }

    private AssertionResult status(Expectation e) {
        int s = response.status();
        long v = (Long) e.value();
        String actual = String.valueOf(s);
        if (e.op().equals("class")) {
            return result(e, s / 100 == v, v + "xx", actual);
        }
        boolean ok = compare(BigDecimal.valueOf(s), e.op(), BigDecimal.valueOf(v));
        return result(e, ok, e.op().equals("==") ? String.valueOf(v) : e.op() + " " + v, actual);
    }

    private AssertionResult header(Expectation e) {
        List<String> values = response.header(e.name());
        String actual = values.isEmpty() ? NONE : String.join(", ", values);
        String v = (String) e.value();
        return switch (e.op()) {
            case "exists" -> result(e, !values.isEmpty(), "exists", actual);
            case "not exists" -> result(e, values.isEmpty(), "not exists", actual);
            case "==" -> result(e, values.contains(v), v, actual);
            default -> result(e, values.stream().anyMatch(x -> x.contains(v)), "contains " + v, actual);
        };
    }

    private AssertionResult json(Expectation e) {
        Object root = json();
        String op = e.op();
        String expected = switch (op) {
            case "exists", "not exists" -> op;
            case "==" -> Json.write(e.value());
            default -> op.startsWith("size") ? op + " " + e.value() : op + " " + Json.write(e.value());
        };
        if (!jsonValid) {
            return result(e, false, expected, NOT_JSON);
        }
        Object v = e.path().eval(root);
        boolean missing = v == JsonPath.MISSING;
        String actual = missing ? NONE : Json.write(v);
        if (op.equals("exists")) {
            return result(e, !missing, expected, actual);
        }
        if (op.equals("not exists")) {
            return result(e, missing, expected, actual);
        }
        if (missing) {
            return result(e, false, expected, NONE);
        }
        if (op.startsWith("size")) {
            Integer size = v instanceof List<?> l ? Integer.valueOf(l.size())
                    : v instanceof Map<?, ?> m ? Integer.valueOf(m.size())
                    : v instanceof String s ? Integer.valueOf(s.length()) : null;
            if (size == null) {
                return result(e, false, expected, actual + " (크기를 셀 수 없음)");
            }
            boolean ok = compare(BigDecimal.valueOf(size), op.substring(5), BigDecimal.valueOf((Long) e.value()));
            return result(e, ok, expected, String.valueOf(size));
        }
        Object want = e.value();
        boolean ok = switch (op) {
            case "==" -> Json.valueEquals(v, want);
            case "!=" -> !Json.valueEquals(v, want);
            case "contains" -> contains(v, want);
            default -> v instanceof Number n && compare(Json.toDecimal(n), op, Json.toDecimal((Number) want));
        };
        return result(e, ok, expected, actual);
    }

    private static boolean contains(Object actual, Object want) {
        if (actual instanceof String s) {
            return want instanceof String w && s.contains(w);
        }
        if (actual instanceof List<?> list) {
            return list.stream().anyMatch(x -> Json.valueEquals(x, want));
        }
        if (actual instanceof Map<?, ?> map) {
            return want instanceof String w && map.containsKey(w);
        }
        return false;
    }

    private static boolean compare(BigDecimal a, String op, BigDecimal b) {
        int c = a.compareTo(b);
        return switch (op) {
            case "==" -> c == 0;
            case "!=" -> c != 0;
            case ">" -> c > 0;
            case "<" -> c < 0;
            case ">=" -> c >= 0;
            case "<=" -> c <= 0;
            default -> false;
        };
    }

    private static AssertionResult result(Expectation e, boolean passed, String expected, String actual) {
        return new AssertionResult(e.text(), e.implicit(), passed, expected, actual);
    }
}
