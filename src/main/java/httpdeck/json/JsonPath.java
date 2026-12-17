package httpdeck.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** JSONPath subset: {@code $}, {@code .key}, {@code ["key"]}, {@code [n]}. */
public final class JsonPath {
    /** Returned by {@link #eval} when the path does not exist. */
    public static final Object MISSING = new Object() {
        @Override
        public String toString() {
            return "(missing)";
        }
    };

    private final String text;
    private final List<Object> segments;

    private JsonPath(String text, List<Object> segments) {
        this.text = text;
        this.segments = segments;
    }

    public String text() {
        return text;
    }

    public static JsonPath parse(String path) {
        String p = path.trim();
        if (!p.startsWith("$")) {
            throw new JsonException("JSONPath는 $로 시작해야 합니다: " + path);
        }
        List<Object> segments = new ArrayList<>();
        int i = 1;
        while (i < p.length()) {
            char c = p.charAt(i);
            if (c == '.') {
                int start = ++i;
                while (i < p.length() && p.charAt(i) != '.' && p.charAt(i) != '[') {
                    i++;
                }
                if (i == start) {
                    throw new JsonException("JSONPath에 빈 키가 있습니다: " + path);
                }
                segments.add(p.substring(start, i));
            } else if (c == '[') {
                int close;
                if (i + 1 < p.length() && (p.charAt(i + 1) == '"' || p.charAt(i + 1) == '\'')) {
                    char q = p.charAt(i + 1);
                    int end = p.indexOf(q, i + 2);
                    if (end < 0 || end + 1 >= p.length() || p.charAt(end + 1) != ']') {
                        throw new JsonException("JSONPath의 [\"키\"]가 닫히지 않았습니다: " + path);
                    }
                    segments.add(p.substring(i + 2, end));
                    close = end + 1;
                } else {
                    close = p.indexOf(']', i);
                    if (close < 0) {
                        throw new JsonException("JSONPath의 [n]이 닫히지 않았습니다: " + path);
                    }
                    String num = p.substring(i + 1, close).trim();
                    try {
                        int n = Integer.parseInt(num);
                        if (n < 0) {
                            throw new NumberFormatException();
                        }
                        segments.add(n);
                    } catch (NumberFormatException e) {
                        throw new JsonException("JSONPath 색인은 0 이상의 정수여야 합니다: " + path);
                    }
                }
                i = close + 1;
            } else {
                throw new JsonException("JSONPath를 해석할 수 없습니다: " + path);
            }
        }
        return new JsonPath(p, List.copyOf(segments));
    }

    /** Evaluates the path; returns {@link #MISSING} if any segment is absent. */
    public Object eval(Object root) {
        Object cur = root;
        for (Object seg : segments) {
            if (seg instanceof String key) {
                if (cur instanceof Map<?, ?> map && map.containsKey(key)) {
                    cur = map.get(key);
                } else {
                    return MISSING;
                }
            } else {
                int idx = (Integer) seg;
                if (cur instanceof List<?> list && idx < list.size()) {
                    cur = list.get(idx);
                } else {
                    return MISSING;
                }
            }
        }
        return cur;
    }

    @Override
    public String toString() {
        return text;
    }
}
