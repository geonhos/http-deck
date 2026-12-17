package httpdeck.env;

import httpdeck.json.Json;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** http-client.env.json 과 http-client.private.env.json 을 읽습니다. */
public final class Environments {
    public static final String PUBLIC_FILE = "http-client.env.json";
    public static final String PRIVATE_FILE = "http-client.private.env.json";

    private final Map<String, Map<String, String>> pub;
    private final Map<String, Map<String, String>> priv;
    private final boolean hasFiles;
    private final List<String> errors;

    private Environments(Map<String, Map<String, String>> pub, Map<String, Map<String, String>> priv, boolean hasFiles, List<String> errors) {
        this.pub = pub;
        this.priv = priv;
        this.hasFiles = hasFiles;
        this.errors = errors;
    }

    public static Environments load(Path dir) {
        List<String> errors = new ArrayList<>();
        Path p1 = dir.resolve(PUBLIC_FILE), p2 = dir.resolve(PRIVATE_FILE);
        Map<String, Map<String, String>> pub = read(p1, errors);
        Map<String, Map<String, String>> priv = read(p2, errors);
        return new Environments(pub, priv, Files.isRegularFile(p1) || Files.isRegularFile(p2), errors);
    }

    private static Map<String, Map<String, String>> read(Path p, List<String> errors) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        if (!Files.isRegularFile(p)) return out;
        try {
            Object root = Json.parse(Files.readString(p));
            if (!(root instanceof Map<?, ?> m)) {
                errors.add(p.getFileName() + ": 최상위는 객체여야 합니다");
                return out;
            }
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!(e.getValue() instanceof Map<?, ?> vars)) continue;
                Map<String, String> vm = new LinkedHashMap<>();
                for (Map.Entry<?, ?> v : vars.entrySet()) {
                    Object val = v.getValue();
                    vm.put(String.valueOf(v.getKey()), val instanceof String s ? s : Json.write(val));
                }
                out.put(String.valueOf(e.getKey()), vm);
            }
        } catch (IOException | Json.JsonException e) {
            errors.add(p.getFileName() + ": " + e.getMessage());
        }
        return out;
    }

    public boolean hasFiles() { return hasFiles; }

    public List<String> errors() { return errors; }

    public List<String> names() {
        Set<String> names = new LinkedHashSet<>();
        for (String k : pub.keySet()) if (!k.equals("$shared")) names.add(k);
        for (String k : priv.keySet()) if (!k.equals("$shared")) names.add(k);
        return new ArrayList<>(names);
    }

    /** 우선순위(낮은 것부터): 공개 $shared, private $shared, 공개 환경, private 환경. */
    public Map<String, String> vars(String env) {
        Map<String, String> m = new LinkedHashMap<>();
        m.putAll(pub.getOrDefault("$shared", Map.of()));
        m.putAll(priv.getOrDefault("$shared", Map.of()));
        if (env != null) {
            m.putAll(pub.getOrDefault(env, Map.of()));
            m.putAll(priv.getOrDefault(env, Map.of()));
        }
        return m;
    }

    /** 이 환경에서 private 파일이 값을 정하는 변수 이름. */
    public Set<String> secretNames(String env) {
        Set<String> s = new LinkedHashSet<>(priv.getOrDefault("$shared", Map.of()).keySet());
        if (env != null) {
            s.addAll(priv.getOrDefault(env, Map.of()).keySet());
            // 공개 환경 값이 private $shared 를 덮으면 비밀값이 아닙니다.
            for (String k : pub.getOrDefault(env, Map.of()).keySet()) {
                if (!priv.getOrDefault(env, Map.of()).containsKey(k)) s.remove(k);
            }
        }
        return s;
    }

    /** private 파일의 모든 값을 가리는 Masker. */
    public Masker masker() {
        List<String> secrets = new ArrayList<>();
        for (Map<String, String> m : priv.values()) secrets.addAll(m.values());
        return new Masker(secrets);
    }
}
