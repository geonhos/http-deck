package httpdeck.group;

import httpdeck.json.Json;
import httpdeck.json.JsonException;
import httpdeck.parse.HttpFile;
import httpdeck.parse.RequestSpec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Named run configurations read from {@code <dir>/httpdeck.profiles.json}: environment, request scope and variables. */
public final class Profiles {
    public static final String FILE = "httpdeck.profiles.json";
    private static final Set<String> FIELDS = Set.of("env", "include", "exclude", "vars");

    /** The profile file or a profile in it is invalid; the message starts with the file name. */
    public static final class ProfileException extends Exception {
        ProfileException(String message) {
            super(FILE + ": " + message);
        }
    }

    /** @param env null if the profile names none; {@code vars} are plain values, never masked */
    public record Profile(String name, String env, List<String> include, List<String> exclude, Map<String, String> vars) {
        /**
         * The requests this profile selects, in tree order: those under {@code include} (all if empty) and not under
         * {@code exclude}. A path that matches no folder or file is an error.
         */
        public List<RequestSpec> select(Workspace ws) throws ProfileException {
            List<String> filePaths = new ArrayList<>();
            collect(ws.tree(), filePaths);
            for (String p : include) {
                requireMatch("include", p, filePaths);
            }
            for (String p : exclude) {
                requireMatch("exclude", p, filePaths);
            }
            return ws.requests().stream()
                    .filter(r -> (include.isEmpty() || include.stream().anyMatch(p -> covers(p, r.file())))
                            && exclude.stream().noneMatch(p -> covers(p, r.file())))
                    .toList();
        }

        private void requireMatch(String field, String path, List<String> filePaths) throws ProfileException {
            if (filePaths.stream().noneMatch(f -> covers(path, f))) {
                throw new ProfileException("프로필 '" + name + "': " + field + " 경로가 폴더나 .http 파일과 맞지 않습니다: " + path);
            }
        }

        /** A folder path (trailing "/" or naming a folder) covers everything below it; otherwise it names one file. */
        private static boolean covers(String path, String file) {
            if (path.endsWith("/")) {
                return file.startsWith(path);
            }
            return file.equals(path) || file.startsWith(path + "/");
        }

        private static void collect(Folder folder, List<String> out) {
            folder.folders().forEach(f -> collect(f, out));
            folder.files().stream().map(HttpFile::path).forEach(out::add);
        }

        /** Profile {@code vars} with {@code overrides} (such as {@code --var}) on top. */
        public Map<String, String> varsWith(Map<String, String> overrides) {
            Map<String, String> merged = new LinkedHashMap<>(vars);
            merged.putAll(overrides);
            return merged;
        }
    }

    private final Map<String, Profile> profiles;

    private Profiles(Map<String, Profile> profiles) {
        this.profiles = profiles;
    }

    /** Reads {@code <root>/httpdeck.profiles.json}; a missing file means no profiles. */
    public static Profiles load(Path root) throws ProfileException {
        Path file = root.resolve(FILE);
        if (!Files.isRegularFile(file)) {
            return new Profiles(Map.of());
        }
        Object top;
        try {
            top = Json.parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | JsonException e) {
            throw new ProfileException(e.getMessage());
        }
        if (!(top instanceof Map<?, ?> map)) {
            throw new ProfileException("최상위 값은 객체여야 합니다.");
        }
        Map<String, Profile> profiles = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String name = String.valueOf(e.getKey());
            profiles.put(name, profile(name, e.getValue()));
        }
        return new Profiles(profiles);
    }

    private static Profile profile(String name, Object value) throws ProfileException {
        String where = "프로필 '" + name + "': ";
        if (!(value instanceof Map<?, ?> m)) {
            throw new ProfileException(where + "값은 객체여야 합니다.");
        }
        for (Object key : m.keySet()) {
            if (!FIELDS.contains(key)) {
                throw new ProfileException(where + "알 수 없는 필드입니다: " + key + " (env, include, exclude, vars만 씁니다)");
            }
        }
        String env = null;
        if (m.get("env") != null) {
            if (!(m.get("env") instanceof String s) || s.isEmpty()) {
                throw new ProfileException(where + "env는 비어 있지 않은 문자열이어야 합니다.");
            }
            env = s;
        }
        Map<String, String> vars = new LinkedHashMap<>();
        if (m.get("vars") != null) {
            if (!(m.get("vars") instanceof Map<?, ?> v)) {
                throw new ProfileException(where + "vars는 객체여야 합니다.");
            }
            for (Map.Entry<?, ?> e : v.entrySet()) {
                if (!(e.getValue() instanceof String s)) {
                    throw new ProfileException(where + "vars." + e.getKey() + " 값은 문자열이어야 합니다.");
                }
                vars.put(String.valueOf(e.getKey()), s);
            }
        }
        return new Profile(name, env, paths(where, "include", m.get("include")), paths(where, "exclude", m.get("exclude")),
                Map.copyOf(vars));
    }

    private static List<String> paths(String where, String field, Object value) throws ProfileException {
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new ProfileException(where + field + "는 문자열 배열이어야 합니다.");
        }
        List<String> paths = new ArrayList<>();
        for (Object o : list) {
            if (!(o instanceof String s) || s.isEmpty()) {
                throw new ProfileException(where + field + "의 항목은 비어 있지 않은 문자열이어야 합니다.");
            }
            if (s.contains("\\")) {
                throw new ProfileException(where + field + "에 역슬래시(\\)는 쓸 수 없습니다. /로 구분하세요: " + s);
            }
            if (s.startsWith("/") || s.matches("^[A-Za-z]:.*")) {
                throw new ProfileException(where + field + "에 절대 경로는 쓸 수 없습니다: " + s);
            }
            for (String seg : s.split("/", -1)) {
                if (seg.equals("..")) {
                    throw new ProfileException(where + field + "에 '..'는 쓸 수 없습니다: " + s);
                }
            }
            String path = s.startsWith("./") ? s.substring(2) : s;
            if (path.isEmpty()) {
                throw new ProfileException(where + field + "의 경로가 비어 있습니다: " + s);
            }
            paths.add(path);
        }
        return List.copyOf(paths);
    }

    /** Profile names in file order. */
    public List<String> names() {
        return List.copyOf(profiles.keySet());
    }

    /** The profile, or null if there is none by that name. */
    public Profile get(String name) {
        return profiles.get(name);
    }
}
