package httpdeck.env;

import httpdeck.json.Json;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 문자열 안의 비밀값을 *** 로 바꿉니다. URL 인코딩, JSON 이스케이프 형태도 가립니다. */
public final class Masker {
    public static final String MASK = "***";
    private final List<String> needles;

    public Masker(Collection<String> secrets) {
        Set<String> all = new LinkedHashSet<>();
        for (String s : secrets) {
            if (s == null || s.length() < 3) continue; // 너무 짧은 값은 가리면 오히려 다른 글자를 망칩니다.
            all.add(s);
            String form = URLEncoder.encode(s, StandardCharsets.UTF_8);
            all.add(form);
            all.add(form.replace("+", "%20"));
            String js = Json.quote(s);
            all.add(js.substring(1, js.length() - 1));
            all.add(java.util.Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)));
        }
        needles = new ArrayList<>(all);
        needles.sort(Comparator.comparingInt(String::length).reversed());
    }

    public static Masker none() { return new Masker(List.of()); }

    public String mask(String s) {
        if (s == null || needles.isEmpty()) return s;
        String out = s;
        for (String n : needles) {
            if (out.contains(n)) out = out.replace(n, MASK);
        }
        return out;
    }

    /** Map/List 안의 모든 문자열을 가린 복사본을 돌려줍니다. */
    @SuppressWarnings("unchecked")
    public Object maskDeep(Object v) {
        if (needles.isEmpty()) return v;
        if (v instanceof String s) return mask(s);
        if (v instanceof Map<?, ?> m) {
            Map<String, Object> out = new java.util.LinkedHashMap<>();
            for (Map.Entry<?, ?> e : m.entrySet()) out.put(String.valueOf(e.getKey()), maskDeep(e.getValue()));
            return out;
        }
        if (v instanceof List<?> l) {
            List<Object> out = new ArrayList<>();
            for (Object o : l) out.add(maskDeep(o));
            return out;
        }
        return v;
    }
}
