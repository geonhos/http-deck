package httpdeck.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 최소 JSON 파서와 직렬화기. 객체는 LinkedHashMap, 배열은 ArrayList, 정수는 Long, 실수는 BigDecimal. */
public final class Json {
    private Json() {}

    public static final class JsonException extends RuntimeException {
        public JsonException(String msg) { super(msg); }
    }

    public static Object parse(String text) {
        Parser p = new Parser(text);
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.i < text.length()) throw p.err("남은 문자가 있습니다");
        return v;
    }

    public static String write(Object v) {
        StringBuilder sb = new StringBuilder();
        write(sb, v, -1, 0);
        return sb.toString();
    }

    public static String pretty(Object v) {
        StringBuilder sb = new StringBuilder();
        write(sb, v, 2, 0);
        return sb.toString();
    }

    private static void write(StringBuilder sb, Object v, int indent, int depth) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof String s) {
            quote(sb, s);
        } else if (v instanceof Boolean b) {
            sb.append(b);
        } else if (v instanceof BigDecimal d) {
            BigDecimal st = d.stripTrailingZeros();
            sb.append(st.scale() <= 0 ? st.toBigInteger().toString() : st.toPlainString());
        } else if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d)) sb.append("null");
            else write(sb, new BigDecimal(Double.toString(d)), indent, depth);
        } else if (v instanceof Number n) {
            sb.append(n.toString());
        } else if (v instanceof Map<?, ?> m) {
            if (m.isEmpty()) { sb.append("{}"); return; }
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                newline(sb, indent, depth + 1);
                quote(sb, String.valueOf(e.getKey()));
                sb.append(indent >= 0 ? ": " : ":");
                write(sb, e.getValue(), indent, depth + 1);
            }
            newline(sb, indent, depth);
            sb.append('}');
        } else if (v instanceof Iterable<?> it) {
            if (!it.iterator().hasNext()) { sb.append("[]"); return; }
            sb.append('[');
            boolean first = true;
            for (Object o : it) {
                if (!first) sb.append(',');
                first = false;
                newline(sb, indent, depth + 1);
                write(sb, o, indent, depth + 1);
            }
            newline(sb, indent, depth);
            sb.append(']');
        } else if (v instanceof Object[] arr) {
            write(sb, List.of(arr), indent, depth);
        } else {
            quote(sb, v.toString());
        }
    }

    private static void newline(StringBuilder sb, int indent, int depth) {
        if (indent < 0) return;
        sb.append('\n');
        sb.append(" ".repeat(indent * depth));
    }

    public static String quote(String s) {
        StringBuilder sb = new StringBuilder();
        quote(sb, s);
        return sb.toString();
    }

    private static void quote(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20 || c == ' ' || c == ' ') sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }

    private static final java.util.regex.Pattern NUMBER =
            java.util.regex.Pattern.compile("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?");

    private static final class Parser {
        final String s;
        int i;

        Parser(String s) { this.s = s; }

        JsonException err(String msg) { return new JsonException("JSON 오류(위치 " + i + "): " + msg); }

        void ws() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') i++;
                else break;
            }
        }

        Object value() {
            if (i >= s.length()) throw err("값이 없습니다");
            char c = s.charAt(i);
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) yield number();
                    throw err("알 수 없는 문자 '" + c + "'");
                }
            };
        }

        Object literal(String word, Object v) {
            if (!s.startsWith(word, i)) throw err(word + " 이(가) 필요합니다");
            i += word.length();
            return v;
        }

        /** 너무 깊은 중첩은 재귀 파서의 스택을 넘치게 하므로 오류로 처리합니다. */
        static final int MAX_DEPTH = 512;
        int depth;

        void enter() {
            if (++depth > MAX_DEPTH) throw err("중첩이 너무 깊습니다 (최대 " + MAX_DEPTH + ")");
        }

        Map<String, Object> object() {
            enter();
            Map<String, Object> m = new LinkedHashMap<>();
            i++;
            ws();
            if (peek() == '}') { i++; depth--; return m; }
            while (true) {
                ws();
                if (peek() != '"') throw err("키는 문자열이어야 합니다");
                String k = string();
                ws();
                if (peek() != ':') throw err("':' 이(가) 필요합니다");
                i++;
                ws();
                m.put(k, value());
                ws();
                char c = peek();
                if (c == ',') { i++; continue; }
                if (c == '}') { i++; depth--; return m; }
                throw err("',' 또는 '}' 이(가) 필요합니다");
            }
        }

        List<Object> array() {
            enter();
            List<Object> l = new ArrayList<>();
            i++;
            ws();
            if (peek() == ']') { i++; depth--; return l; }
            while (true) {
                ws();
                l.add(value());
                ws();
                char c = peek();
                if (c == ',') { i++; continue; }
                if (c == ']') { i++; depth--; return l; }
                throw err("',' 또는 ']' 이(가) 필요합니다");
            }
        }

        char peek() {
            if (i >= s.length()) throw err("예상치 못한 끝");
            return s.charAt(i);
        }

        String string() {
            i++;
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (i >= s.length()) throw err("문자열이 끝나지 않았습니다");
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (i >= s.length()) throw err("잘못된 이스케이프");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length() || !s.substring(i, i + 4).matches("[0-9A-Fa-f]{4}")) throw err("잘못된 \\u 이스케이프");
                            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> throw err("잘못된 이스케이프 \\" + e);
                    }
                } else if (c < 0x20) {
                    throw err("문자열 안에 제어 문자가 있습니다");
                } else {
                    sb.append(c);
                }
            }
        }

        /** RFC 8259 숫자 문법: -?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)? */
        Object number() {
            int start = i;
            if (s.charAt(i) == '-') i++;
            boolean fractional = false;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c >= '0' && c <= '9') i++;
                else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') { fractional = true; i++; }
                else break;
            }
            String num = s.substring(start, i);
            // 오류 메시지에 값을 넣지 않습니다. private 환경 파일의 비밀값이 화면에 나올 수 있습니다.
            if (!NUMBER.matcher(num).matches()) throw err("잘못된 숫자");
            try {
                if (!fractional) {
                    BigInteger bi = new BigInteger(num);
                    if (bi.bitLength() < 64) return bi.longValue();
                    return new BigDecimal(bi);
                }
                return new BigDecimal(num);
            } catch (NumberFormatException e) {
                throw err("잘못된 숫자");
            }
        }
    }
}
