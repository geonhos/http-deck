package httpdeck.env;

import httpdeck.json.Json;
import httpdeck.json.JsonException;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Replaces every secret value (and its URL- and JSON-escaped forms) with {@code ***}. A secret written with any mix
 * of literal characters and JSON escapes ({@code \\uXXXX}, {@code \\/}, ...) is masked too.
 */
public final class Masker {
    public static final String MASK = "***";
    public static final Masker NONE = new Masker(List.of());
    private static final Pattern PERCENT_HEX = Pattern.compile("%[0-9A-F]{2}");

    private final List<String> secrets;
    private final List<String> needles;
    /** Digit-only secrets, matched only where no digit sits on either side; they have no escaped forms. */
    private final List<Pattern> digitSecrets;

    public Masker(Collection<String> secrets) {
        Set<String> plain = new LinkedHashSet<>();
        Set<String> variants = new LinkedHashSet<>();
        Set<String> digits = new LinkedHashSet<>();
        for (String s : secrets) {
            if (!maskable(s)) {
                continue;
            }
            if (isDigits(s)) {
                digits.add(s);
                continue;
            }
            plain.add(s);
            variants.add(s);
            String form = URLEncoder.encode(s, StandardCharsets.UTF_8);
            for (String url : List.of(form, form.replace("+", "%20"))) {
                variants.add(url);
                variants.add(PERCENT_HEX.matcher(url).replaceAll(m -> m.group().toLowerCase(Locale.ROOT)));
            }
            String quoted = Json.quote(s);
            String inner = quoted.substring(1, quoted.length() - 1);
            for (String json : List.of(inner, inner.replace("/", "\\/"))) {
                variants.add(json);
                variants.add(unicodeEscape(json, false, "%04x"));
                variants.add(unicodeEscape(json, false, "%04X"));
            }
            variants.add(unicodeEscape(s, true, "%04x"));
            variants.add(unicodeEscape(s, true, "%04X"));
        }
        this.secrets = longestFirst(plain);
        this.needles = longestFirst(variants);
        this.digitSecrets = longestFirst(digits).stream()
                .map(d -> Pattern.compile("(?<![0-9])" + Pattern.quote(d) + "(?![0-9])")).toList();
    }

    /**
     * Whether a secret is masked. Blank values are not, and neither are values shorter than 4 characters or equal to
     * {@code true}, {@code false} or {@code null}: replacing such a value wherever it appears would corrupt unrelated
     * text (secret {@code 1} turns {@code {"id":1,"count":10}} into invalid JSON in stored runs and reports).
     * {@link Environments#warnings()} names the variables that are left unmasked this way. A digit-only secret (PIN,
     * OTP, account number) is masked, but only where no digit sits on either side, so {@code 482913} is masked in
     * {@code pin=482913} and left alone inside {@code 1734820482913}; a JSON number equal to it becomes {@code "***"}.
     */
    public static boolean maskable(String s) {
        return s != null && !s.isBlank() && s.length() >= 4 && !Set.of("true", "false", "null").contains(s);
    }

    private static boolean isDigits(String s) {
        return s.chars().allMatch(c -> c >= '0' && c <= '9');
    }

    private static List<String> longestFirst(Set<String> set) {
        List<String> list = new ArrayList<>(set);
        list.sort(Comparator.comparingInt(String::length).reversed());
        return List.copyOf(list);
    }

    /** JSON {@code \\uXXXX} escapes for every char ({@code all}) or only for non-ASCII chars. */
    private static String unicodeEscape(String s, boolean all, String hex) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (all || c > 0x7f) {
                sb.append("\\u").append(String.format(hex, (int) c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public String mask(String text) {
        if (text == null || (needles.isEmpty() && digitSecrets.isEmpty())) {
            return text;
        }
        String out = maskEscaped(text);
        for (String n : needles) {
            if (out.contains(n)) {
                out = out.replace(n, MASK);
            }
        }
        for (Pattern p : digitSecrets) {
            out = p.matcher(out).replaceAll(MASK);
        }
        return out;
    }

    /**
     * Finds secrets in the text with its JSON escapes decoded and replaces each matching original span, so any mix of
     * escaped and literal characters (Go's {@code \\u0026}, .NET's {@code \\u002B}, ...) is masked.
     */
    private String maskEscaped(String text) {
        if (text.indexOf('\\') < 0) {
            return text;
        }
        int n = text.length();
        StringBuilder decoded = new StringBuilder(n);
        int[] from = new int[n + 1]; // from[k]: offset in text where decoded char k starts
        for (int i = 0; i < n; ) {
            from[decoded.length()] = i;
            int len = escapeLength(text, i);
            decoded.append(len == 1 ? text.charAt(i) : unescape(text, i, len));
            i += len;
        }
        from[decoded.length()] = n;
        String d = decoded.toString();
        List<int[]> spans = new ArrayList<>();
        for (String s : secrets) {
            for (int k = d.indexOf(s); k >= 0; k = d.indexOf(s, k + s.length())) {
                spans.add(new int[] {from[k], from[k + s.length()]});
            }
        }
        if (spans.isEmpty()) {
            return text;
        }
        spans.sort(Comparator.comparingInt(span -> span[0]));
        StringBuilder out = new StringBuilder(n);
        int pos = 0;
        for (int[] span : spans) {
            if (span[0] < pos) { // overlaps the span just masked
                pos = Math.max(pos, span[1]);
                continue;
            }
            out.append(text, pos, span[0]).append(MASK);
            pos = span[1];
        }
        return out.append(text, pos, n).toString();
    }

    /** Length of the JSON escape at {@code i}, or 1 for a plain character. */
    private static int escapeLength(String text, int i) {
        if (text.charAt(i) != '\\' || i + 1 >= text.length()) {
            return 1;
        }
        char c = text.charAt(i + 1);
        if ("\"\\/bfnrt".indexOf(c) >= 0) {
            return 2;
        }
        if (c == 'u' && i + 6 <= text.length()) {
            for (int j = i + 2; j < i + 6; j++) {
                if (Character.digit(text.charAt(j), 16) < 0) {
                    return 1;
                }
            }
            return 6;
        }
        return 1;
    }

    private static char unescape(String text, int i, int len) {
        if (len == 6) {
            return (char) Integer.parseInt(text.substring(i + 2, i + 6), 16);
        }
        return switch (text.charAt(i + 1)) {
            case 'b' -> '\b';
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            default -> text.charAt(i + 1);
        };
    }

    /**
     * Masks a response body. If it is JSON (any top-level value), every decoded string (and key) is masked too, so a
     * secret written with escapes the text forms miss cannot reappear when the body is parsed; a changed body is
     * re-serialized.
     */
    public String maskBody(String text) {
        if (text == null || (needles.isEmpty() && digitSecrets.isEmpty())) {
            return text;
        }
        try {
            Object tree = Json.parse(text.trim());
            Object masked = maskTree(tree);
            if (!Objects.equals(masked, tree)) {
                return mask(Json.write(masked));
            }
        } catch (JsonException ignored) {
            // not JSON: mask as text
        }
        return mask(text);
    }

    private Object maskTree(Object value) {
        if (value instanceof String s) {
            return mask(s);
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> out = new LinkedHashMap<>();
            map.forEach((k, v) -> out.put(mask(String.valueOf(k)), maskTree(v)));
            return out;
        }
        if (value instanceof List<?> list) {
            List<Object> out = new ArrayList<>();
            list.forEach(v -> out.add(maskTree(v)));
            return out;
        }
        if (value instanceof Number n && digitSecrets.stream().anyMatch(p -> p.matcher(Json.write(n)).find())) {
            return MASK; // a string, so the re-serialized body stays valid JSON
        }
        return value;
    }
}
