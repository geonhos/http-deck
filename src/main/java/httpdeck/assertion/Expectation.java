package httpdeck.assertion;

import httpdeck.json.Json;
import httpdeck.json.JsonPath;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One parsed {@code # @expect} line. */
public final class Expectation {
    public enum Kind { STATUS, HEADER, JSON, BODY, TIME, IMPLICIT }

    public final Kind kind;
    /** Text after {@code @expect}, as written. */
    public final String source;
    /** Header name or JSON path text. */
    public final String target;
    /** Operator: exists, not exists, ==, !=, >, <, >=, <=, contains, size ==. */
    public final String op;
    /** The expected value: a JSON literal value, or a bare string for header/body. */
    public final Object value;
    public final JsonPath path;
    /** For status: exact code or range hundreds digit. */
    public final int statusCode;
    public final boolean statusRange;

    private Expectation(Kind kind, String source, String target, String op, Object value,
                        JsonPath path, int statusCode, boolean statusRange) {
        this.kind = kind;
        this.source = source;
        this.target = target;
        this.op = op;
        this.value = value;
        this.path = path;
        this.statusCode = statusCode;
        this.statusRange = statusRange;
    }

    public static Expectation implicit() {
        return new Expectation(Kind.IMPLICIT, "status < 400", "status", "<", 400L, null, 400, false);
    }

    private static final Pattern STATUS = Pattern.compile("(?i)status\\s+(\\d{3}|[1-5]xx)");
    private static final Pattern HEADER = Pattern.compile("(?i)header\\s+([^\\s]+)\\s+(not\\s+exists|exists|==|contains)(?:\\s+(.*))?");
    private static final Pattern BODY = Pattern.compile("(?i)body\\s+contains\\s+(.+)");
    private static final Pattern TIME = Pattern.compile("(?i)time\\s*(<=|<)\\s*(\\d+)\\s*(?:ms)?");
    private static final Pattern JSON_OP = Pattern.compile("(?i)(not\\s+exists|exists|size\\s*==|==|!=|>=|<=|>|<|contains)(?:\\s+(.*))?");

    /** Parses the text after {@code @expect}. Throws IllegalArgumentException with a Korean message. */
    public static Expectation parse(String text) {
        String t = text.trim();
        Matcher m;
        if ((m = STATUS.matcher(t)).matches()) {
            String v = m.group(1).toLowerCase(Locale.ROOT);
            if (v.endsWith("xx")) {
                return new Expectation(Kind.STATUS, t, "status", "range", v, null, v.charAt(0) - '0', true);
            }
            return new Expectation(Kind.STATUS, t, "status", "==", Long.parseLong(v), null, Integer.parseInt(v), false);
        }
        if (t.regionMatches(true, 0, "status", 0, 6)) {
            throw new IllegalArgumentException("status 검증은 숫자 코드(예: 200)나 범위(예: 2xx)여야 합니다");
        }
        if ((m = HEADER.matcher(t)).matches()) {
            String op = normOp(m.group(2));
            String raw = m.group(3);
            boolean needsValue = op.equals("==") || op.equals("contains");
            if (needsValue && (raw == null || raw.isBlank())) {
                throw new IllegalArgumentException("header 검증의 '" + op + "' 뒤에 값이 필요합니다");
            }
            if (!needsValue && raw != null && !raw.isBlank()) {
                throw new IllegalArgumentException("header 검증의 '" + op + "' 뒤에는 값을 쓰지 않습니다");
            }
            return new Expectation(Kind.HEADER, t, m.group(1), op, needsValue ? literalOrBare(raw) : null, null, 0, false);
        }
        if (t.regionMatches(true, 0, "header", 0, 6)) {
            throw new IllegalArgumentException("header 검증 형식: header <이름> exists | not exists | == 값 | contains 값");
        }
        if ((m = BODY.matcher(t)).matches()) {
            return new Expectation(Kind.BODY, t, "body", "contains", literalOrBare(m.group(1)), null, 0, false);
        }
        if (t.regionMatches(true, 0, "body", 0, 4)) {
            throw new IllegalArgumentException("body 검증 형식: body contains 값");
        }
        if ((m = TIME.matcher(t)).matches()) {
            return new Expectation(Kind.TIME, t, "time", m.group(1), Long.parseLong(m.group(2)), null, 0, false);
        }
        if (t.regionMatches(true, 0, "time", 0, 4)) {
            throw new IllegalArgumentException("time 검증 형식: time < 밀리초 또는 time <= 밀리초");
        }
        if (t.regionMatches(true, 0, "json", 0, 4) && (t.length() == 4 || Character.isWhitespace(t.charAt(4)))) {
            String rest = t.substring(4).trim();
            int end = pathEnd(rest);
            String pathText = rest.substring(0, end);
            JsonPath path = JsonPath.parse(pathText);
            String after = rest.substring(end).trim();
            if (after.isEmpty()) {
                throw new IllegalArgumentException("json 검증에 연산자가 없습니다");
            }
            Matcher om = JSON_OP.matcher(after);
            if (!om.matches()) {
                throw new IllegalArgumentException("json 검증의 연산자를 알 수 없습니다: " + after);
            }
            String op = normOp(om.group(1));
            String raw = om.group(2);
            boolean needsValue = !(op.equals("exists") || op.equals("not exists"));
            Object value = null;
            if (needsValue) {
                if (raw == null || raw.isBlank()) {
                    throw new IllegalArgumentException("json 검증의 '" + op + "' 뒤에 값이 필요합니다");
                }
                value = literal(raw);
                if (op.equals("size ==") && !(value instanceof Number)) {
                    throw new IllegalArgumentException("size == 뒤에는 숫자가 와야 합니다");
                }
            } else if (raw != null && !raw.isBlank()) {
                throw new IllegalArgumentException("json 검증의 '" + op + "' 뒤에는 값을 쓰지 않습니다");
            }
            return new Expectation(Kind.JSON, t, path.source(), op, value, path, 0, false);
        }
        throw new IllegalArgumentException("알 수 없는 @expect 형식입니다: " + t);
    }

    private static String normOp(String op) {
        String o = op.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        return o.equals("size==") ? "size ==" : o;
    }

    /** Index just past the JSON path token (stops at whitespace outside brackets/quotes). */
    private static int pathEnd(String s) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == '\\') {
                    i++;
                } else if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            } else if (Character.isWhitespace(c) && depth == 0) {
                return i;
            }
        }
        return s.length();
    }

    private static Object literal(String raw) {
        try {
            return Json.parse(raw.trim());
        } catch (Json.JsonException e) {
            throw new IllegalArgumentException("값은 JSON 리터럴이어야 합니다(숫자, \"문자열\", true, false, null): " + raw.trim());
        }
    }

    private static Object literalOrBare(String raw) {
        String r = raw.trim();
        try {
            return Json.parse(r);
        } catch (Json.JsonException e) {
            return r;
        }
    }

    /** Human-readable expected value. */
    public String expectedText() {
        return switch (kind) {
            case IMPLICIT -> "< 400";
            case STATUS -> statusRange ? (String) value : String.valueOf(value);
            case TIME -> op + " " + value + "ms";
            case HEADER, JSON -> switch (op) {
                case "exists" -> "존재";
                case "not exists" -> "없음";
                case "==" -> show(value);
                case "size ==" -> "size == " + show(value);
                default -> op + " " + show(value);
            };
            case BODY -> "contains " + show(value);
        };
    }

    static String show(Object v) {
        return Json.stringify(v);
    }
}
