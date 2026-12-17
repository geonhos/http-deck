package httpdeck.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** JSONPath subset: {@code $}, {@code .key}, {@code ["key"]}, {@code [n]}. */
public final class JsonPath {
    /** Result of evaluating a path. {@code value} may be null for a JSON null when {@code found}. */
    public record Found(boolean found, Object value) {
        static final Found MISSING = new Found(false, null);
    }

    private final String source;
    private final List<Object> segments; // String keys or Integer indexes

    private JsonPath(String source, List<Object> segments) {
        this.source = source;
        this.segments = segments;
    }

    public String source() {
        return source;
    }

    public static JsonPath parse(String path) {
        String p = path.trim();
        if (!p.startsWith("$")) {
            throw new IllegalArgumentException("JSONPath는 $로 시작해야 합니다: " + path);
        }
        List<Object> segs = new ArrayList<>();
        int i = 1;
        while (i < p.length()) {
            char c = p.charAt(i);
            if (c == '.') {
                int j = i + 1;
                while (j < p.length() && p.charAt(j) != '.' && p.charAt(j) != '[') {
                    j++;
                }
                String key = p.substring(i + 1, j);
                if (key.isEmpty()) {
                    throw new IllegalArgumentException("JSONPath에 빈 키가 있습니다: " + path);
                }
                if (key.equals("*")) {
                    throw new IllegalArgumentException("JSONPath 와일드카드는 지원하지 않습니다: " + path);
                }
                segs.add(key);
                i = j;
            } else if (c == '[') {
                int close;
                if (i + 1 < p.length() && (p.charAt(i + 1) == '"' || p.charAt(i + 1) == '\'')) {
                    char q = p.charAt(i + 1);
                    StringBuilder key = new StringBuilder();
                    int j = i + 2;
                    while (j < p.length() && p.charAt(j) != q) {
                        if (p.charAt(j) == '\\' && j + 1 < p.length()) {
                            j++;
                        }
                        key.append(p.charAt(j));
                        j++;
                    }
                    if (j + 1 >= p.length() || p.charAt(j + 1) != ']') {
                        throw new IllegalArgumentException("JSONPath의 [\"키\"]가 닫히지 않았습니다: " + path);
                    }
                    segs.add(key.toString());
                    close = j + 1;
                } else {
                    close = p.indexOf(']', i);
                    if (close < 0) {
                        throw new IllegalArgumentException("JSONPath의 [가 닫히지 않았습니다: " + path);
                    }
                    String n = p.substring(i + 1, close).trim();
                    try {
                        int idx = Integer.parseInt(n);
                        if (idx < 0) {
                            throw new NumberFormatException();
                        }
                        segs.add(idx);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("JSONPath 인덱스는 0 이상의 정수여야 합니다: " + path);
                    }
                }
                i = close + 1;
            } else {
                throw new IllegalArgumentException("JSONPath를 해석할 수 없습니다: " + path);
            }
        }
        return new JsonPath(p, segs);
    }

    public Found eval(Object root) {
        Object cur = root;
        for (Object seg : segments) {
            if (seg instanceof String key) {
                if (!(cur instanceof Map<?, ?> m) || !m.containsKey(key)) {
                    return Found.MISSING;
                }
                cur = m.get(key);
            } else {
                int idx = (Integer) seg;
                if (!(cur instanceof List<?> l) || idx >= l.size()) {
                    return Found.MISSING;
                }
                cur = l.get(idx);
            }
        }
        return new Found(true, cur);
    }

    @Override
    public String toString() {
        return source;
    }
}
