package httpdeck.env;

import httpdeck.json.Json;
import httpdeck.json.JsonException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/** Reads {@code http-client.env.json} and {@code http-client.private.env.json}. */
public final class Environments {
    public static final String PUBLIC_FILE = "http-client.env.json";
    public static final String PRIVATE_FILE = "http-client.private.env.json";
    private static final String SHARED = "$shared";

    private final Map<String, Map<String, String>> pub;
    private final Map<String, Map<String, String>> priv;
    private final boolean publicFile;
    private final boolean privateFile;
    private final List<String> errors;
    private final List<String> warnings = new ArrayList<>();
    private final Masker masker;

    private Environments(Map<String, Map<String, String>> pub, Map<String, Map<String, String>> priv,
                         boolean publicFile, boolean privateFile, List<String> errors) {
        this.pub = pub;
        this.priv = priv;
        this.publicFile = publicFile;
        this.privateFile = privateFile;
        this.errors = List.copyOf(errors);
        List<String> secrets = new ArrayList<>();
        List<String> unmasked = new ArrayList<>();
        priv.forEach((env, vars) -> vars.forEach((name, value) -> {
            secrets.add(value);
            if (!value.isBlank() && !Masker.maskable(value)) {
                unmasked.add(env + "." + name);
            }
        }));
        this.masker = new Masker(secrets);
        if (!unmasked.isEmpty()) {
            warnings.add(PRIVATE_FILE + "의 값이 4자 미만이거나 true/false/null이라 가리지 않습니다: "
                    + String.join(", ", unmasked));
        }
    }

    public static Environments load(Path root) {
        List<String> errors = new ArrayList<>();
        Path pubPath = root.resolve(PUBLIC_FILE);
        Path privPath = root.resolve(PRIVATE_FILE);
        return new Environments(read(pubPath, errors), read(privPath, errors),
                Files.isRegularFile(pubPath), Files.isRegularFile(privPath), errors);
    }

    private static Map<String, Map<String, String>> read(Path file, List<String> errors) {
        Map<String, Map<String, String>> envs = new LinkedHashMap<>();
        if (!Files.isRegularFile(file)) {
            return envs;
        }
        try {
            Object root = Json.parse(Files.readString(file, StandardCharsets.UTF_8));
            if (!(root instanceof Map<?, ?> map)) {
                errors.add(file.getFileName() + ": 최상위 값은 객체여야 합니다.");
                return envs;
            }
            for (Map.Entry<?, ?> e : map.entrySet()) {
                Map<String, String> vars = new LinkedHashMap<>();
                if (e.getValue() instanceof Map<?, ?> values) {
                    for (Map.Entry<?, ?> v : values.entrySet()) {
                        Object val = v.getValue();
                        vars.put(String.valueOf(v.getKey()), val == null ? "" : val instanceof String s ? s : Json.write(val));
                    }
                }
                envs.put(String.valueOf(e.getKey()), vars);
            }
        } catch (IOException | JsonException e) {
            errors.add(file.getFileName() + ": " + e.getMessage());
        }
        return envs;
    }

    /** Environment names from both files, sorted, without {@code $shared}. */
    public List<String> names() {
        TreeSet<String> names = new TreeSet<>(pub.keySet());
        names.addAll(priv.keySet());
        names.remove(SHARED);
        return List.copyOf(names);
    }

    public boolean has(String env) {
        return env != null && names().contains(env);
    }

    public boolean hasPublicFile() {
        return publicFile;
    }

    public boolean hasPrivateFile() {
        return privateFile;
    }

    public List<String> errors() {
        return errors;
    }

    /** Problems that do not stop loading, such as private values too short to mask ({@link Masker#maskable}). */
    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    /** Masks every maskable value that came from the private file. */
    public Masker masker() {
        return masker;
    }

    /** Lookup with priority: captures (literal, never expanded), file variables, private env, public env, private $shared, public $shared. */
    public Variables variables(String env, Map<String, String> fileVars, Map<String, String> captures) {
        return variables(env, Map.of(), fileVars, captures);
    }

    /**
     * Like {@link #variables(String, Map, Map)} with {@code overrides} (profile vars, then {@code --var} on top)
     * ranked below captures and above file variables.
     */
    public Variables variables(String env, Map<String, String> overrides, Map<String, String> fileVars,
                               Map<String, String> captures) {
        Map<String, String> none = Map.of();
        return new Variables(captures, List.of(
                overrides,
                fileVars,
                env == null ? none : priv.getOrDefault(env, none),
                env == null ? none : pub.getOrDefault(env, none),
                priv.getOrDefault(SHARED, none),
                pub.getOrDefault(SHARED, none)));
    }
}
