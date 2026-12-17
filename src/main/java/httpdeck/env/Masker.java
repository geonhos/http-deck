package httpdeck.env;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Replaces every occurrence of a secret value with {@code ***}. */
public final class Masker {
    public static final String MASK = "***";
    private final List<String> secrets;

    public Masker(Collection<String> values) {
        Set<String> all = new LinkedHashSet<>();
        for (String v : values) {
            if (v == null || v.isEmpty()) {
                continue;
            }
            all.add(v);
            all.add(URLEncoder.encode(v, StandardCharsets.UTF_8));
            all.add(URLEncoder.encode(v, StandardCharsets.UTF_8).replace("+", "%20"));
            String jsonEscaped = httpdeck.json.Json.quote(v);
            all.add(jsonEscaped.substring(1, jsonEscaped.length() - 1));
        }
        all.remove("");
        List<String> list = new ArrayList<>(all);
        list.sort(Comparator.comparingInt(String::length).reversed());
        this.secrets = List.copyOf(list);
    }

    public static Masker none() {
        return new Masker(List.of());
    }

    public String mask(String s) {
        if (s == null || secrets.isEmpty()) {
            return s;
        }
        String out = s;
        for (String secret : secrets) {
            if (out.contains(secret)) {
                out = out.replace(secret, MASK);
            }
        }
        return out;
    }

    public boolean isEmpty() {
        return secrets.isEmpty();
    }
}
