package httpdeck.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** JSONPath 부분 집합: $, .key, ["key"], [n] */
public final class JsonPath {
    private JsonPath() {}

    public record Result(boolean found, Object value) {
        static final Result MISSING = new Result(false, null);
    }

    /** 경로를 조각(String 키 또는 Integer 인덱스)으로 나눕니다. */
    public static List<Object> segments(String path) {
        if (path == null || !path.startsWith("$")) throw new IllegalArgumentException("JSONPath는 $로 시작해야 합니다: " + path);
        List<Object> out = new ArrayList<>();
        int i = 1;
        while (i < path.length()) {
            char c = path.charAt(i);
            if (c == '.') {
                int j = i + 1;
                while (j < path.length() && path.charAt(j) != '.' && path.charAt(j) != '[') j++;
                String key = path.substring(i + 1, j);
                if (key.isEmpty()) throw new IllegalArgumentException("빈 키: " + path);
                out.add(key);
                i = j;
            } else if (c == '[') {
                int close;
                if (i + 1 < path.length() && (path.charAt(i + 1) == '"' || path.charAt(i + 1) == '\'')) {
                    char q = path.charAt(i + 1);
                    int endQ = path.indexOf(q, i + 2);
                    if (endQ < 0 || endQ + 1 >= path.length() || path.charAt(endQ + 1) != ']')
                        throw new IllegalArgumentException("닫히지 않은 [\"키\"]: " + path);
                    out.add(path.substring(i + 2, endQ));
                    close = endQ + 1;
                } else {
                    close = path.indexOf(']', i);
                    if (close < 0) throw new IllegalArgumentException("닫히지 않은 [: " + path);
                    String idx = path.substring(i + 1, close).trim();
                    try {
                        int n = Integer.parseInt(idx);
                        if (n < 0) throw new NumberFormatException();
                        out.add(n);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("잘못된 인덱스 [" + idx + "]: " + path);
                    }
                }
                i = close + 1;
            } else {
                throw new IllegalArgumentException("잘못된 JSONPath: " + path);
            }
        }
        return out;
    }

    public static void validate(String path) { segments(path); }

    public static Result eval(Object root, String path) {
        Object cur = root;
        for (Object seg : segments(path)) {
            if (seg instanceof String key) {
                if (!(cur instanceof Map<?, ?> m) || !m.containsKey(key)) return Result.MISSING;
                cur = m.get(key);
            } else {
                int idx = (Integer) seg;
                if (!(cur instanceof List<?> l) || idx >= l.size()) return Result.MISSING;
                cur = l.get(idx);
            }
        }
        return new Result(true, cur);
    }
}
