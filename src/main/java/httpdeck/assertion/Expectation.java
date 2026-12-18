package httpdeck.assertion;

import httpdeck.json.Json;
import httpdeck.json.JsonPath;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** `# @expect ...` 한 줄을 해석하고 판정합니다. */
public final class Expectation {
    private static final String NONE = "(없음)";

    private final String expr;
    private final String target;   // status, header, json, body, time
    private final String subject;  // 헤더 이름 또는 JSONPath
    private final String op;       // exists, not exists, ==, !=, >, <, >=, <=, contains, size, range, code
    private final String sizeOp;   // size 뒤의 비교 연산자
    private final Object value;    // 기대값
    private final boolean implicit;

    private Expectation(String expr, String target, String subject, String op, String sizeOp, Object value, boolean implicit) {
        this.expr = expr;
        this.target = target;
        this.subject = subject;
        this.op = op;
        this.sizeOp = sizeOp;
        this.value = value;
        this.implicit = implicit;
    }

    public String expr() { return expr; }

    /** `@expect`가 없을 때 쓰는 암묵 검증 `status < 400`. */
    public static Expectation implicit() {
        return new Expectation("status < 400", "status", null, "<", null, 400L, true);
    }

    public static Expectation parse(String text) {
        String expr = text.trim();
        Cursor c = new Cursor(expr);
        String target = c.word();
        switch (target) {
            case "status" -> {
                String v = c.rest();
                if (v.startsWith("==")) v = v.substring(2).trim();
                if (v.matches("[1-5]xx")) return new Expectation(expr, target, null, "range", null, v, false);
                if (v.matches("\\d{3}")) return new Expectation(expr, target, null, "==", null, Long.parseLong(v), false);
                throw new IllegalArgumentException("status 뒤에는 200 같은 숫자나 2xx 같은 범위가 와야 합니다: " + expr);
            }
            case "header" -> {
                String name = c.word();
                if (name.isEmpty()) throw new IllegalArgumentException("header 뒤에 헤더 이름이 필요합니다: " + expr);
                String rest = c.rest();
                if (rest.equals("exists")) return new Expectation(expr, target, name, "exists", null, null, false);
                if (rest.equals("not exists")) return new Expectation(expr, target, name, "not exists", null, null, false);
                Cursor rc = new Cursor(rest);
                String op = rc.word();
                if (op.equals("==") || op.equals("contains")) {
                    String v = rc.rest();
                    if (v.isEmpty()) throw new IllegalArgumentException(op + " 뒤에 값이 필요합니다: " + expr);
                    return new Expectation(expr, target, name, op, null, looseLiteral(v), false);
                }
                throw new IllegalArgumentException("header 연산자는 exists, not exists, ==, contains 입니다: " + expr);
            }
            case "json" -> {
                String path = c.pathToken();
                try {
                    JsonPath.validate(path);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException(e.getMessage());
                }
                String rest = c.rest();
                if (rest.equals("exists")) return new Expectation(expr, target, path, "exists", null, null, false);
                if (rest.equals("not exists")) return new Expectation(expr, target, path, "not exists", null, null, false);
                Cursor rc = new Cursor(rest);
                String op = rc.word();
                String sizeOp = null;
                if (op.equals("size")) {
                    sizeOp = rc.word();
                    if (!List.of("==", "!=", ">", "<", ">=", "<=").contains(sizeOp))
                        throw new IllegalArgumentException("size 뒤에는 == 같은 비교 연산자가 필요합니다: " + expr);
                } else if (!List.of("==", "!=", ">", "<", ">=", "<=", "contains").contains(op)) {
                    throw new IllegalArgumentException("json 연산자는 exists, not exists, ==, !=, >, <, >=, <=, contains, size == 입니다: " + expr);
                }
                String v = rc.rest();
                if (v.isEmpty()) throw new IllegalArgumentException(op + " 뒤에 값이 필요합니다: " + expr);
                Object lit = strictLiteral(v, expr);
                if ((sizeOp != null || List.of(">", "<", ">=", "<=").contains(op)) && !(lit instanceof Number))
                    throw new IllegalArgumentException("비교 값은 숫자여야 합니다: " + expr);
                return new Expectation(expr, target, path, sizeOp != null ? "size" : op, sizeOp, lit, false);
            }
            case "body" -> {
                String op = c.word();
                if (!op.equals("contains")) throw new IllegalArgumentException("body 연산자는 contains 입니다: " + expr);
                String v = c.rest();
                if (v.isEmpty()) throw new IllegalArgumentException("contains 뒤에 값이 필요합니다: " + expr);
                return new Expectation(expr, target, null, "contains", null, looseLiteral(v), false);
            }
            case "time" -> {
                String op = c.word();
                if (!op.equals("<") && !op.equals("<=")) throw new IllegalArgumentException("time 연산자는 <, <= 입니다: " + expr);
                String v = c.rest();
                if (!v.matches("\\d+")) throw new IllegalArgumentException("time 값은 밀리초 숫자여야 합니다: " + expr);
                return new Expectation(expr, target, null, op, null, Long.parseLong(v), false);
            }
            default -> throw new IllegalArgumentException("알 수 없는 검증 대상 '" + target + "'. status, header, json, body, time 중 하나를 쓰세요: " + expr);
        }
    }

    private static Object strictLiteral(String v, String expr) {
        try {
            Object o = Json.parse(v);
            if (o instanceof Map || o instanceof List) return o;
            return o;
        } catch (Json.JsonException e) {
            throw new IllegalArgumentException("값은 JSON 리터럴(숫자, \"문자열\", true, false, null)이어야 합니다: " + v);
        }
    }

    private static Object looseLiteral(String v) {
        try {
            Object o = Json.parse(v);
            return o instanceof String ? o : v;
        } catch (Json.JsonException e) {
            return v;
        }
    }

    private static String text(Object v) {
        return v instanceof String s ? s : Json.write(v);
    }

    private String expectedText() {
        return switch (target) {
            case "status" -> implicit ? "< 400" : (op.equals("range") ? (String) value : String.valueOf(value));
            case "time" -> op + " " + value + " ms";
            default -> {
                if (op.equals("exists") || op.equals("not exists")) yield op;
                if (op.equals("size")) yield "size " + sizeOp + " " + Json.write(value);
                if (target.equals("json")) yield op + " " + Json.write(value);
                yield op + " " + Json.quote(text(value));
            }
        };
    }

    public AssertionResult evaluate(ResponseData r) {
        return evaluate(r, java.util.function.UnaryOperator.identity());
    }

    /** display: 실제값 글자를 줄이기 전에 적용합니다(비밀값 가림). 잘린 비밀값 앞부분은 나중에 가릴 수 없기 때문입니다. */
    public AssertionResult evaluate(ResponseData r, java.util.function.UnaryOperator<String> display) {
        String expected = expectedText();
        String exprLabel = implicit ? "status < 400 (암묵 검증)" : expr;
        switch (target) {
            case "status" -> {
                boolean ok = switch (op) {
                    case "range" -> r.status() / 100 == ((String) value).charAt(0) - '0';
                    case "<" -> r.status() < (Long) value;
                    default -> r.status() == (Long) value;
                };
                return new AssertionResult(exprLabel, expected, String.valueOf(r.status()), ok, implicit);
            }
            case "time" -> {
                long lim = (Long) value;
                boolean ok = op.equals("<") ? r.timeMs() < lim : r.timeMs() <= lim;
                return new AssertionResult(exprLabel, expected, r.timeMs() + " ms", ok, false);
            }
            case "body" -> {
                String needle = text(value);
                boolean ok = r.body() != null && r.body().contains(needle);
                return new AssertionResult(exprLabel, expected, ok ? "포함함" : "포함하지 않음: " + abbreviate(r.body() == null ? null : display.apply(r.body())), ok, false);
            }
            case "header" -> {
                String actual = r.header(subject);
                boolean ok = switch (op) {
                    case "exists" -> actual != null;
                    case "not exists" -> actual == null;
                    case "==" -> actual != null && actual.equals(text(value));
                    default -> actual != null && actual.contains(text(value));
                };
                return new AssertionResult(exprLabel, expected, actual == null ? NONE : actual, ok, false);
            }
            default -> {
                Object root;
                try {
                    root = Json.parse(r.body() == null ? "" : r.body());
                } catch (Json.JsonException e) {
                    return new AssertionResult(exprLabel, expected, "응답 본문이 JSON이 아닙니다", false, false);
                }
                JsonPath.Result res = JsonPath.eval(root, subject);
                String actualText = res.found() ? Json.write(res.value()) : NONE;
                boolean ok;
                switch (op) {
                    case "exists" -> ok = res.found();
                    case "not exists" -> ok = !res.found();
                    case "==" -> ok = res.found() && jsonEquals(res.value(), value);
                    case "!=" -> ok = res.found() && !jsonEquals(res.value(), value);
                    case "contains" -> ok = res.found() && contains(res.value(), value);
                    case "size" -> {
                        Integer size = size(res.value());
                        if (res.found() && size != null) actualText = "size " + size;
                        ok = res.found() && size != null && compare(new BigDecimal(size), num(value), sizeOp);
                    }
                    default -> ok = res.found() && res.value() instanceof Number n && compare(num(n), num(value), op);
                }
                return new AssertionResult(exprLabel, expected, actualText, ok, false);
            }
        }
    }

    private static String abbreviate(String s) {
        if (s == null) return "";
        return s.length() > 200 ? s.substring(0, 200) + "…" : s;
    }

    private static BigDecimal num(Object o) { return new BigDecimal(o.toString()); }

    private static boolean compare(BigDecimal a, BigDecimal b, String op) {
        int c = a.compareTo(b);
        return switch (op) {
            case "==" -> c == 0;
            case "!=" -> c != 0;
            case ">" -> c > 0;
            case "<" -> c < 0;
            case ">=" -> c >= 0;
            default -> c <= 0;
        };
    }

    private static Integer size(Object v) {
        if (v instanceof List<?> l) return l.size();
        if (v instanceof Map<?, ?> m) return m.size();
        if (v instanceof String s) return s.length();
        return null;
    }

    private static boolean contains(Object actual, Object expected) {
        if (actual instanceof String s) return s.contains(text(expected));
        if (actual instanceof List<?> l) return l.stream().anyMatch(x -> jsonEquals(x, expected));
        if (actual instanceof Map<?, ?> m) return expected instanceof String k && m.containsKey(k);
        return false;
    }

    static boolean jsonEquals(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) return num(x).compareTo(num(y)) == 0;
        if (a instanceof List<?> la && b instanceof List<?> lb) {
            if (la.size() != lb.size()) return false;
            for (int i = 0; i < la.size(); i++) if (!jsonEquals(la.get(i), lb.get(i))) return false;
            return true;
        }
        if (a instanceof Map<?, ?> ma && b instanceof Map<?, ?> mb) {
            if (!ma.keySet().equals(mb.keySet())) return false;
            for (Object k : ma.keySet()) if (!jsonEquals(ma.get(k), mb.get(k))) return false;
            return true;
        }
        return Objects.equals(a, b);
    }

    /** 공백으로 나뉜 낱말과, 대괄호·따옴표 안의 공백을 건너뛰는 경로 토큰을 읽습니다. */
    private static final class Cursor {
        final String s;
        int i;

        Cursor(String s) { this.s = s.trim(); }

        void skip() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

        String word() {
            skip();
            int st = i;
            while (i < s.length() && !Character.isWhitespace(s.charAt(i))) i++;
            return s.substring(st, i);
        }

        String pathToken() {
            skip();
            int st = i;
            int depth = 0;
            char quote = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (quote != 0) { if (c == quote) quote = 0; }
                else if (c == '"' || c == '\'') { if (depth > 0) quote = c; }
                else if (c == '[') depth++;
                else if (c == ']') depth--;
                else if (Character.isWhitespace(c) && depth == 0) break;
                i++;
            }
            return s.substring(st, i);
        }

        String rest() {
            skip();
            return s.substring(i).trim();
        }
    }
}
