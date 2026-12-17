package httpdeck.env;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces {@code {{name}}} placeholders. Priority, highest first:
 * {@code @capture}, file variables, private env, public env, {@code $shared}.
 * Produces the real text (sent on the wire) and a masked text (secrets as ***).
 */
public final class Resolver {
    public static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^{}\\s]+)\\s*}}");
    private static final int MAX_DEPTH = 10;

    /** Substitution output. Unresolved placeholders are left as written in both texts. */
    public record Result(String actual, String masked, Set<String> missing) {}

    private final Map<String, String> captures;
    private final Map<String, String> fileVars;
    private final Map<String, EnvConfig.Var> env;

    public Resolver(Map<String, String> captures, Map<String, String> fileVars, Map<String, EnvConfig.Var> env) {
        this.captures = captures == null ? Map.of() : captures;
        this.fileVars = fileVars == null ? Map.of() : fileVars;
        this.env = env == null ? Map.of() : env;
    }

    public Result resolve(String text) {
        Set<String> missing = new LinkedHashSet<>();
        StringBuilder actual = new StringBuilder();
        StringBuilder masked = new StringBuilder();
        expand(text == null ? "" : text, actual, masked, missing, 0, new LinkedHashSet<>());
        return new Result(actual.toString(), masked.toString(), missing);
    }

    private void expand(String text, StringBuilder actual, StringBuilder masked, Set<String> missing,
                        int depth, Set<String> stack) {
        Matcher m = PLACEHOLDER.matcher(text);
        int last = 0;
        while (m.find()) {
            String lit = text.substring(last, m.start());
            actual.append(lit);
            masked.append(lit);
            last = m.end();
            String name = m.group(1);
            String placeholder = m.group();
            if (name.startsWith("$")) {
                String v = dynamic(name);
                if (v == null) {
                    missing.add(name);
                    actual.append(placeholder);
                    masked.append(placeholder);
                } else {
                    actual.append(v);
                    masked.append(v);
                }
                continue;
            }
            if (depth >= MAX_DEPTH || stack.contains(name)) {
                missing.add(name);
                actual.append(placeholder);
                masked.append(placeholder);
                continue;
            }
            String value;
            boolean secret = false;
            if (captures.containsKey(name)) {
                value = captures.get(name);
            } else if (fileVars.containsKey(name)) {
                value = fileVars.get(name);
            } else if (env.containsKey(name)) {
                EnvConfig.Var v = env.get(name);
                value = v.value();
                secret = v.secret();
            } else {
                missing.add(name);
                actual.append(placeholder);
                masked.append(placeholder);
                continue;
            }
            stack.add(name);
            StringBuilder a = new StringBuilder();
            StringBuilder s = new StringBuilder();
            expand(value, a, s, missing, depth + 1, stack);
            stack.remove(name);
            actual.append(a);
            masked.append(secret ? Masker.MASK : s);
        }
        String tail = text.substring(last);
        actual.append(tail);
        masked.append(tail);
    }

    private static String dynamic(String name) {
        return switch (name) {
            case "$uuid", "$random.uuid" -> UUID.randomUUID().toString();
            case "$timestamp" -> String.valueOf(System.currentTimeMillis() / 1000);
            case "$randomInt" -> String.valueOf(ThreadLocalRandom.current().nextInt(0, 1000));
            default -> null;
        };
    }

    /** Names referenced by {@code {{...}}} in the text (dynamic variables excluded). */
    public static Set<String> referenced(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) {
            return out;
        }
        Matcher m = PLACEHOLDER.matcher(text);
        while (m.find()) {
            if (!m.group(1).startsWith("$")) {
                out.add(m.group(1));
            }
        }
        return out;
    }
}
