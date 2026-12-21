package httpdeck.env;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Layered variable lookup and {@code {{name}}} substitution. */
public final class Variables {
    private static final Pattern REF = Pattern.compile("\\{\\{\\s*([^{}\\s]+)\\s*\\}\\}");
    private static final int MAX_DEPTH = 10;

    /** Substituted text; unresolved references stay as literal {@code {{name}}} and are listed in {@code missing}. */
    public record Result(String text, Set<String> missing) {
    }

    private final Map<String, String> literal;
    private final List<Map<String, String>> layers;

    /** @param layers highest priority first */
    public Variables(List<Map<String, String>> layers) {
        this(Map.of(), layers);
    }

    /** @param literal highest priority; its values are substituted as-is and never expanded again */
    public Variables(Map<String, String> literal, List<Map<String, String>> layers) {
        this.literal = Map.copyOf(literal);
        this.layers = List.copyOf(layers);
    }

    public String lookup(String name) {
        String lit = literal.get(name);
        if (lit != null) {
            return lit;
        }
        for (Map<String, String> layer : layers) {
            String v = layer.get(name);
            if (v != null) {
                return v;
            }
        }
        return null;
    }

    public Result substitute(String text) {
        Set<String> missing = new LinkedHashSet<>();
        String out = text == null ? null : substitute(text, missing, new ArrayList<>());
        return new Result(out, missing);
    }

    private String substitute(String text, Set<String> missing, List<String> resolving) {
        Matcher m = REF.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = dynamic(name);
            if (value == null) {
                value = literal.get(name);
            }
            if (value == null) {
                value = lookup(name);
                if (value != null && value.contains("{{")) {
                    if (resolving.contains(name) || resolving.size() >= MAX_DEPTH) {
                        missing.add(name + " (순환 참조)");
                        m.appendReplacement(sb, Matcher.quoteReplacement(m.group()));
                        continue;
                    } else {
                        resolving.add(name);
                        value = substitute(value, missing, resolving);
                        resolving.remove(resolving.size() - 1);
                    }
                }
            }
            if (value == null) {
                missing.add(name);
                value = m.group();
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String dynamic(String name) {
        return switch (name) {
            case "$uuid" -> UUID.randomUUID().toString();
            case "$timestamp" -> String.valueOf(Instant.now().getEpochSecond());
            case "$randomInt" -> String.valueOf(ThreadLocalRandom.current().nextInt(1000));
            default -> null;
        };
    }

    /** Names referenced as {@code {{name}}} in the text, excluding dynamic variables. */
    public static List<String> referencedNames(String text) {
        List<String> names = new ArrayList<>();
        if (text == null) {
            return names;
        }
        Matcher m = REF.matcher(text);
        while (m.find()) {
            String name = m.group(1);
            if (dynamic(name) == null && !names.contains(name)) {
                names.add(name);
            }
        }
        return names;
    }
}
