package httpdeck.env;

import httpdeck.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Reads http-client.env.json and http-client.private.env.json. */
public final class EnvConfig {
    public static final String PUBLIC_FILE = "http-client.env.json";
    public static final String PRIVATE_FILE = "http-client.private.env.json";
    public static final String SHARED = "$shared";

    /** A variable value and whether it came from the private file. */
    public record Var(String value, boolean secret) {}

    private final Map<String, Object> pub;
    private final Map<String, Object> priv;
    public final boolean hasPublicFile;
    public final boolean hasPrivateFile;
    public final List<String> errors = new ArrayList<>();

    private EnvConfig(Map<String, Object> pub, Map<String, Object> priv, boolean hasPublic, boolean hasPrivate) {
        this.pub = pub;
        this.priv = priv;
        this.hasPublicFile = hasPublic;
        this.hasPrivateFile = hasPrivate;
    }

    public static EnvConfig load(Path dir) {
        List<String> errors = new ArrayList<>();
        Path p = dir.resolve(PUBLIC_FILE);
        Path s = dir.resolve(PRIVATE_FILE);
        Map<String, Object> pub = read(p, errors);
        Map<String, Object> priv = read(s, errors);
        EnvConfig c = new EnvConfig(pub, priv, Files.isRegularFile(p), Files.isRegularFile(s));
        c.errors.addAll(errors);
        return c;
    }

    public static EnvConfig of(String publicJson, String privateJson) {
        List<String> errors = new ArrayList<>();
        Map<String, Object> pub = publicJson == null ? Map.of() : Json.asMap(Json.parse(publicJson));
        Map<String, Object> priv = privateJson == null ? Map.of() : Json.asMap(Json.parse(privateJson));
        EnvConfig c = new EnvConfig(pub, priv, publicJson != null, privateJson != null);
        c.errors.addAll(errors);
        return c;
    }

    private static Map<String, Object> read(Path file, List<String> errors) {
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        try {
            Object v = Json.parse(Files.readString(file, StandardCharsets.UTF_8));
            Map<String, Object> m = Json.asMap(v);
            if (m == null) {
                errors.add(file.getFileName() + ": 최상위는 객체여야 합니다");
                return Map.of();
            }
            return m;
        } catch (IOException | Json.JsonException e) {
            errors.add(file.getFileName() + ": " + e.getMessage());
            return Map.of();
        }
    }

    /** Environment names from both files, in file order, without {@code $shared}. */
    public List<String> names() {
        Set<String> out = new LinkedHashSet<>();
        for (String k : pub.keySet()) {
            if (!k.equals(SHARED)) {
                out.add(k);
            }
        }
        for (String k : priv.keySet()) {
            if (!k.equals(SHARED)) {
                out.add(k);
            }
        }
        return new ArrayList<>(out);
    }

    public boolean has(String env) {
        return names().contains(env);
    }

    /**
     * Variables for the environment. Priority, highest first:
     * private env, public env, private $shared, public $shared.
     */
    public Map<String, Var> vars(String env) {
        Map<String, Var> out = new LinkedHashMap<>();
        put(out, pub.get(SHARED), false);
        put(out, priv.get(SHARED), true);
        if (env != null && !env.isEmpty()) {
            put(out, pub.get(env), false);
            put(out, priv.get(env), true);
        }
        return out;
    }

    private static void put(Map<String, Var> out, Object section, boolean secret) {
        Map<String, Object> m = Json.asMap(section);
        if (m == null) {
            return;
        }
        for (Map.Entry<String, Object> e : m.entrySet()) {
            Object v = e.getValue();
            String s = v == null ? "" : v instanceof String str ? str : Json.stringify(v);
            out.put(e.getKey(), new Var(s, secret));
        }
    }

    /** Every value in the private file, for any environment: all of them are masked everywhere. */
    public List<String> allSecretValues() {
        List<String> out = new ArrayList<>();
        for (Object section : priv.values()) {
            Map<String, Object> m = Json.asMap(section);
            if (m == null) {
                continue;
            }
            for (Object v : m.values()) {
                if (v == null) {
                    continue;
                }
                String s = v instanceof String str ? str : Json.stringify(v);
                if (!s.isEmpty()) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
