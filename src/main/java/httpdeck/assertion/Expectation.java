package httpdeck.assertion;

import httpdeck.json.Json;
import httpdeck.json.JsonException;
import httpdeck.json.JsonPath;

import java.util.Locale;

/**
 * One parsed {@code @expect} line.
 *
 * @param text     original text after {@code @expect}
 * @param kind     what is checked
 * @param name     header name for {@link Kind#HEADER}
 * @param path     JSONPath for {@link Kind#JSON}
 * @param op       operator: exists, not exists, ==, !=, &gt;, &lt;, &gt;=, &lt;=, contains, size ==, ..., or "class" for Nxx
 * @param value    expected value: JSON literal for json, string for header/body, Long for status/time/size
 * @param implicit true for the implicit {@code status < 400}
 */
public record Expectation(String text, Kind kind, String name, JsonPath path, String op, Object value, boolean implicit) {
    public enum Kind { STATUS, HEADER, JSON, BODY, TIME }

    private static final String[] OPS = {">=", "<=", "==", "!=", ">", "<"};

    public static Expectation implicitStatus() {
        return new Expectation("status < 400", Kind.STATUS, null, null, "<", 400L, true);
    }

    /** Parses the text after {@code @expect}; throws IllegalArgumentException with a readable message. */
    public static Expectation parse(String text) {
        String t = text.trim();
        String[] first = splitFirst(t);
        String target = first[0].toLowerCase(Locale.ROOT);
        String rest = first[1];
        switch (target) {
            case "status":
                return parseStatus(t, rest);
            case "header": {
                String[] h = splitFirst(rest);
                if (h[0].isEmpty()) {
                    throw new IllegalArgumentException("헤더 이름이 없습니다: " + t);
                }
                String[] opValue = parseOp(t, h[1], new String[]{"==", "contains"}, true);
                Object value = opValue[1] == null ? null : looseString(opValue[1]);
                return new Expectation(t, Kind.HEADER, h[0], null, opValue[0], value, false);
            }
            case "json": {
                int end = pathEnd(rest);
                String pathText = rest.substring(0, end);
                if (pathText.isEmpty()) {
                    throw new IllegalArgumentException("JSONPath가 없습니다: " + t);
                }
                JsonPath path;
                try {
                    path = JsonPath.parse(pathText);
                } catch (JsonException e) {
                    throw new IllegalArgumentException(e.getMessage());
                }
                String after = rest.substring(end).trim();
                if (after.toLowerCase(Locale.ROOT).startsWith("size")
                        && (after.length() == 4 || Character.isWhitespace(after.charAt(4)))) {
                    String[] opValue = parseOp(t, after.substring(4).trim(), OPS, false);
                    return new Expectation(t, Kind.JSON, null, path, "size " + opValue[0], parseLong(t, opValue[1]), false);
                }
                String[] opValue = parseOp(t, after, new String[]{">=", "<=", "==", "!=", ">", "<", "contains"}, true);
                Object value = null;
                if (opValue[1] != null) {
                    try {
                        value = Json.parse(opValue[1]);
                    } catch (JsonException e) {
                        throw new IllegalArgumentException("값은 JSON 리터럴이어야 합니다(문자열은 따옴표로 감쌉니다): " + opValue[1]);
                    }
                    if (opValue[0].startsWith(">") || opValue[0].startsWith("<")) {
                        if (!(value instanceof Number)) {
                            throw new IllegalArgumentException("크기 비교 값은 숫자여야 합니다: " + opValue[1]);
                        }
                    }
                }
                return new Expectation(t, Kind.JSON, null, path, opValue[0], value, false);
            }
            case "body": {
                String[] opValue = parseOp(t, rest, new String[]{"contains"}, false);
                return new Expectation(t, Kind.BODY, null, null, opValue[0], looseString(opValue[1]), false);
            }
            case "time": {
                String[] opValue = parseOp(t, rest, new String[]{"<=", "<"}, false);
                return new Expectation(t, Kind.TIME, null, null, opValue[0], parseLong(t, opValue[1]), false);
            }
            default:
                throw new IllegalArgumentException("알 수 없는 검증 대상입니다(status, header, json, body, time): " + t);
        }
    }

    private static Expectation parseStatus(String t, String rest) {
        String r = rest.trim();
        if (r.matches("\\d{3}")) {
            return new Expectation(t, Kind.STATUS, null, null, "==", Long.parseLong(r), false);
        }
        if (r.matches("[1-5][xX][xX]")) {
            return new Expectation(t, Kind.STATUS, null, null, "class", (long) (r.charAt(0) - '0'), false);
        }
        String[] opValue = parseOp(t, r, OPS, false);
        return new Expectation(t, Kind.STATUS, null, null, opValue[0], parseLong(t, opValue[1]), false);
    }

    /** Returns {op, value-or-null}; value is null only for "exists" and "not exists". */
    private static String[] parseOp(String t, String rest, String[] ops, boolean existsAllowed) {
        String r = rest.trim();
        String lower = r.toLowerCase(Locale.ROOT);
        if (existsAllowed && lower.equals("exists")) {
            return new String[]{"exists", null};
        }
        if (existsAllowed && lower.replaceAll("\\s+", " ").equals("not exists")) {
            return new String[]{"not exists", null};
        }
        for (String op : ops) {
            if (lower.startsWith(op)) {
                String value = r.substring(op.length());
                boolean word = Character.isLetter(op.charAt(0));
                if (word && !value.isEmpty() && !Character.isWhitespace(value.charAt(0))) {
                    continue;
                }
                value = value.trim();
                if (value.isEmpty()) {
                    throw new IllegalArgumentException(op + " 뒤에 값이 없습니다: " + t);
                }
                return new String[]{op, value};
            }
        }
        throw new IllegalArgumentException("연산자를 알 수 없습니다: " + t);
    }

    private static long parseLong(String t, String v) {
        try {
            return Long.parseLong(v.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("숫자가 필요합니다: " + t);
        }
    }

    /** Quoted JSON string or bare text. */
    private static String looseString(String v) {
        if (v.startsWith("\"")) {
            try {
                if (Json.parse(v) instanceof String s) {
                    return s;
                }
            } catch (JsonException ignored) {
                // fall through to bare text
            }
        }
        return v;
    }

    private static String[] splitFirst(String s) {
        String t = s.trim();
        int i = 0;
        while (i < t.length() && !Character.isWhitespace(t.charAt(i))) {
            i++;
        }
        return new String[]{t.substring(0, i), t.substring(i).trim()};
    }

    /** End index of a JSONPath token: first whitespace outside brackets and quotes. */
    private static int pathEnd(String s) {
        int depth = 0;
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            } else if (Character.isWhitespace(c) && depth <= 0) {
                return i;
            }
        }
        return s.length();
    }
}
