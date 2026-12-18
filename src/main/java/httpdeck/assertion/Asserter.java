package httpdeck.assertion;

import httpdeck.json.Json;
import httpdeck.json.JsonPath;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

/** Evaluates expectations against a response. */
public final class Asserter {
    private Asserter() {}

    /** The parts of a response that expectations look at. Header lookup ignores case. */
    public record Response(int status, List<String[]> headers, String body, long timeMs) {
        public List<String> header(String name) {
            List<String> out = new ArrayList<>();
            for (String[] h : headers) {
                if (h[0].equalsIgnoreCase(name)) {
                    out.add(h[1]);
                }
            }
            return out;
        }
    }

    public record Result(String expression, String expected, String actual, boolean passed, boolean implicit) {
        public Map<String, Object> toJson() {
            return Json.obj("expression", expression, "expected", expected, "actual", actual,
                    "passed", passed, "implicit", implicit);
        }
    }

    private static final int MAX_ACTUAL = 500;

    public static List<Result> evaluateAll(List<Expectation> expectations, Response r) {
        return evaluateAll(expectations, r, UnaryOperator.identity());
    }

    /**
     * @param mask applied to response text before it is shortened for the "actual" column, so a secret cut in
     *             half by the shortening is still hidden
     */
    public static List<Result> evaluateAll(List<Expectation> expectations, Response r, UnaryOperator<String> mask) {
        List<Expectation> list = expectations.isEmpty() ? List.of(Expectation.implicit()) : expectations;
        JsonBody body = new JsonBody(r.body());
        List<Result> out = new ArrayList<>();
        for (Expectation e : list) {
            out.add(evaluate(e, r, body, mask));
        }
        return out;
    }

    public static Result evaluate(Expectation e, Response r) {
        return evaluate(e, r, new JsonBody(r.body()), UnaryOperator.identity());
    }

    /** Parses the body as JSON at most once. */
    private static final class JsonBody {
        final String text;
        boolean parsed;
        boolean ok;
        Object value;

        JsonBody(String text) {
            this.text = text;
        }

        boolean ok() {
            if (!parsed) {
                parsed = true;
                try {
                    value = Json.parse(text == null ? "" : text);
                    ok = true;
                } catch (Json.JsonException ex) {
                    ok = false;
                }
            }
            return ok;
        }
    }

    private static Result evaluate(Expectation e, Response r, JsonBody body, UnaryOperator<String> mask) {
        String expected = e.expectedText();
        return switch (e.kind) {
            case IMPLICIT -> new Result("status < 400", expected, String.valueOf(r.status()), r.status() < 400, true);
            case STATUS -> {
                boolean ok = e.statusRange ? r.status() / 100 == e.statusCode : r.status() == e.statusCode;
                yield new Result(e.source, expected, String.valueOf(r.status()), ok, false);
            }
            case TIME -> {
                long limit = ((Number) e.value).longValue();
                boolean ok = e.op.equals("<") ? r.timeMs() < limit : r.timeMs() <= limit;
                yield new Result(e.source, expected, r.timeMs() + "ms", ok, false);
            }
            case BODY -> {
                String needle = e.value instanceof String s ? s : Json.stringify(e.value);
                String text = r.body() == null ? "" : r.body();
                boolean ok = text.contains(needle);
                yield new Result(e.source, expected, ok ? "포함함" : "포함하지 않음: " + clip(mask.apply(text)), ok, false);
            }
            case HEADER -> header(e, r, expected, mask);
            case JSON -> json(e, body, expected, mask);
        };
    }

    private static Result header(Expectation e, Response r, String expected, UnaryOperator<String> mask) {
        List<String> values = r.header(e.target);
        String actual = values.isEmpty() ? "(없음)" : clip(mask.apply(String.join(", ", values)));
        boolean ok = switch (e.op) {
            case "exists" -> !values.isEmpty();
            case "not exists" -> values.isEmpty();
            case "==" -> {
                String want = e.value instanceof String s ? s : Json.stringify(e.value);
                yield values.stream().anyMatch(v -> v.equals(want)) || String.join(", ", values).equals(want);
            }
            case "contains" -> {
                String want = e.value instanceof String s ? s : Json.stringify(e.value);
                yield values.stream().anyMatch(v -> v.contains(want));
            }
            default -> false;
        };
        return new Result(e.source, expected, actual, ok, false);
    }

    private static Result json(Expectation e, JsonBody body, String expected, UnaryOperator<String> mask) {
        if (!body.ok()) {
            return new Result(e.source, expected, "(JSON 아님) " + clip(mask.apply(body.text == null ? "" : body.text)), false, false);
        }
        JsonPath.Found f = e.path.eval(body.value);
        String actual = f.found() ? clip(mask.apply(Json.stringify(f.value()))) : "(없음)";
        boolean ok;
        switch (e.op) {
            case "exists" -> ok = f.found();
            case "not exists" -> ok = !f.found();
            case "==" -> ok = f.found() && Json.deepEquals(f.value(), e.value);
            case "!=" -> ok = f.found() && !Json.deepEquals(f.value(), e.value);
            case ">", "<", ">=", "<=" -> {
                Integer cmp = f.found() ? compare(f.value(), e.value) : null;
                ok = cmp != null && switch (e.op) {
                    case ">" -> cmp > 0;
                    case "<" -> cmp < 0;
                    case ">=" -> cmp >= 0;
                    default -> cmp <= 0;
                };
            }
            case "contains" -> ok = f.found() && contains(f.value(), e.value);
            case "size ==" -> {
                Integer size = f.found() ? size(f.value()) : null;
                if (f.found()) {
                    actual = size == null ? "크기 없음: " + actual : "size " + size;
                }
                ok = size != null && Json.toDecimal(size).compareTo(Json.toDecimal((Number) e.value)) == 0;
            }
            default -> ok = false;
        }
        return new Result(e.source, expected, actual, ok, false);
    }

    private static Integer compare(Object actual, Object want) {
        if (actual instanceof Number a && want instanceof Number b) {
            BigDecimal x = Json.toDecimal(a);
            return x.compareTo(Json.toDecimal(b));
        }
        if (actual instanceof String a && want instanceof String b) {
            return a.compareTo(b);
        }
        return null;
    }

    private static boolean contains(Object actual, Object want) {
        if (actual instanceof String s) {
            return s.contains(want instanceof String w ? w : Json.stringify(want));
        }
        if (actual instanceof List<?> l) {
            for (Object o : l) {
                if (Json.deepEquals(o, want)) {
                    return true;
                }
            }
            return false;
        }
        if (actual instanceof Map<?, ?> m) {
            return want instanceof String w && m.containsKey(w);
        }
        return false;
    }

    private static Integer size(Object v) {
        if (v instanceof List<?> l) {
            return l.size();
        }
        if (v instanceof Map<?, ?> m) {
            return m.size();
        }
        if (v instanceof String s) {
            return s.length();
        }
        return null;
    }

    private static String clip(String s) {
        return s.length() > MAX_ACTUAL ? s.substring(0, MAX_ACTUAL) + "…" : s;
    }
}
