package httpdeck.env;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {{변수}} 치환. 우선순위: @capture, 파일 변수, private 환경, 공개 환경, $shared.
 * real 은 실제 요청용, masked 는 비밀값을 *** 로 가린 표시용입니다.
 */
public final class Resolver {
    public static final Pattern VAR = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*\\}\\}");

    public record Resolved(String real, String masked, Set<String> missing) {}

    private final Map<String, String> captures;
    private final Map<String, String> fileVars;
    private final Map<String, String> envVars;
    private final Set<String> secretNames;

    public Resolver(Map<String, String> captures, Map<String, String> fileVars, Environments envs, String env) {
        this.captures = captures;
        this.fileVars = fileVars;
        this.envVars = envs.vars(env);
        this.secretNames = envs.secretNames(env);
    }

    /** 템플릿에서 쓰는 변수 이름. */
    public static Set<String> referenced(String template) {
        Set<String> out = new LinkedHashSet<>();
        if (template == null) return out;
        Matcher m = VAR.matcher(template);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** capture 없이 이 변수를 풀 수 있는지(파일 변수, 환경, 동적 변수). */
    public boolean resolvableWithoutCapture(String name) {
        if (name.startsWith("$")) return isDynamic(name);
        if (fileVars.containsKey(name)) return resolve(fileVars.get(name), 0, false).missing().isEmpty();
        return envVars.containsKey(name);
    }

    public Resolved resolve(String template) {
        return resolve(template, 0, true);
    }

    private Resolved resolve(String template, int depth, boolean useCaptures) {
        Set<String> missing = new LinkedHashSet<>();
        if (template == null) return new Resolved(null, null, missing);
        StringBuilder real = new StringBuilder(), masked = new StringBuilder();
        Matcher m = VAR.matcher(template);
        int last = 0;
        while (m.find()) {
            real.append(template, last, m.start());
            masked.append(template, last, m.start());
            last = m.end();
            String name = m.group(1);
            String r = null, mk = null;
            if (name.startsWith("$")) {
                r = dynamic(name);
                mk = r;
            } else if (useCaptures && captures.containsKey(name)) {
                r = captures.get(name);
                mk = r;
            } else if (fileVars.containsKey(name) && depth < 10) {
                Resolved inner = resolve(fileVars.get(name), depth + 1, useCaptures);
                if (inner.missing().isEmpty()) {
                    r = inner.real();
                    mk = inner.masked();
                } else {
                    missing.addAll(inner.missing());
                }
            } else if (envVars.containsKey(name)) {
                r = envVars.get(name);
                mk = secretNames.contains(name) ? Masker.MASK : r;
            }
            if (r == null) {
                if (!(fileVars.containsKey(name) && depth < 10)) missing.add(name);
                real.append(m.group());
                masked.append(m.group());
            } else {
                real.append(r);
                masked.append(mk);
            }
        }
        real.append(template.substring(last));
        masked.append(template.substring(last));
        return new Resolved(real.toString(), masked.toString(), missing);
    }

    private static boolean isDynamic(String name) {
        return name.equals("$uuid") || name.equals("$timestamp") || name.equals("$randomInt")
                || name.equals("$random.uuid") || name.equals("$isoTimestamp");
    }

    private static String dynamic(String name) {
        return switch (name) {
            case "$uuid", "$random.uuid" -> UUID.randomUUID().toString();
            case "$timestamp" -> String.valueOf(System.currentTimeMillis() / 1000);
            case "$isoTimestamp" -> java.time.Instant.now().toString();
            case "$randomInt" -> String.valueOf(ThreadLocalRandom.current().nextInt(0, 1000));
            default -> null;
        };
    }
}
