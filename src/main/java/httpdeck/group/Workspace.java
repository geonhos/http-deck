package httpdeck.group;

import httpdeck.parse.HttpParser;
import httpdeck.parse.ParsedFile;
import httpdeck.parse.RequestDef;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

/** 폴더를 읽어 폴더 → 파일 → 요청 트리와 태그 색인을 만듭니다. */
public final class Workspace {
    private final Path root;
    private final Map<String, Object> tree;
    private final List<RequestDef> requests = new ArrayList<>();
    private final Map<String, RequestDef> byId = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> fileVars = new LinkedHashMap<>();
    private final List<Map<String, Object>> errors = new ArrayList<>();
    /** 지금 읽고 있는 폴더들(위쪽 경로)의 실제 경로. 심볼릭 링크 순환을 끊는 데 씁니다. */
    private final java.util.Set<Path> ancestors = new java.util.HashSet<>();

    private Workspace(Path root) {
        this.root = root;
        this.tree = folder(root, "");
    }

    public static Workspace load(Path dir) {
        return new Workspace(dir.toAbsolutePath().normalize());
    }

    public Path root() { return root; }

    /** 트리 순서의 모든 요청. */
    public List<RequestDef> requests() { return requests; }

    public RequestDef request(String id) { return byId.get(id); }

    public Map<String, String> fileVars(String file) { return fileVars.getOrDefault(file, Map.of()); }

    public List<String> tags() {
        TreeSet<String> t = new TreeSet<>();
        for (RequestDef r : requests) t.addAll(r.tags);
        return new ArrayList<>(t);
    }

    public List<Map<String, Object>> errors() { return errors; }

    public Map<String, Object> tree() { return tree; }

    /** 폴더 노드. .http 가 없는 폴더는 null 입니다. 폴더 먼저, 그다음 파일, 각각 이름순. */
    private Map<String, Object> folder(Path dir, String rel) {
        Path real;
        try {
            real = dir.toRealPath();
        } catch (IOException e) {
            real = dir;
        }
        // 심볼릭 링크가 위쪽 폴더를 가리키면 끝없이 돌므로 건너뜁니다. 순환이 아닌 링크는 그대로 읽습니다.
        if (!ancestors.add(real)) return null;
        try {
            return readFolder(dir, rel);
        } finally {
            ancestors.remove(real);
        }
    }

    private Map<String, Object> readFolder(Path dir, String rel) {
        List<Path> dirs = new ArrayList<>(), files = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                String n = p.getFileName().toString();
                if (n.startsWith(".")) return;
                if (Files.isDirectory(p)) dirs.add(p);
                else if (n.endsWith(".http") && Files.isRegularFile(p)) files.add(p);
            });
        } catch (IOException e) {
            errors.add(err(rel, 0, null, "폴더를 읽을 수 없습니다: " + e.getMessage()));
        }
        Comparator<Path> byName = Comparator.comparing(p -> p.getFileName().toString());
        dirs.sort(byName);
        files.sort(byName);
        List<Object> children = new ArrayList<>();
        for (Path d : dirs) {
            String r = rel.isEmpty() ? d.getFileName().toString() : rel + "/" + d.getFileName();
            Map<String, Object> f = folder(d, r);
            if (f != null) children.add(f);
        }
        for (Path f : files) {
            String r = rel.isEmpty() ? f.getFileName().toString() : rel + "/" + f.getFileName();
            children.add(file(f, r));
        }
        if (children.isEmpty() && !rel.isEmpty()) return null;
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", "folder");
        node.put("name", rel.isEmpty() ? root.getFileName() == null ? "/" : root.getFileName().toString() : dir.getFileName().toString());
        node.put("path", rel);
        node.put("children", children);
        return node;
    }

    private Map<String, Object> file(Path path, String rel) {
        Map<String, Object> node = new LinkedHashMap<>();
        node.put("type", "file");
        node.put("name", path.getFileName().toString());
        node.put("path", rel);
        List<Object> children = new ArrayList<>();
        try {
            ParsedFile pf = HttpParser.parse(rel, Files.readString(path), path.getParent());
            fileVars.put(rel, pf.fileVars());
            for (RequestDef r : pf.requests()) {
                requests.add(r);
                byId.put(r.id, r);
                children.add(requestNode(r));
                if (r.error != null) errors.add(err(rel, r.errorLine, r.id, r.error));
            }
        } catch (IOException | RuntimeException e) {
            node.put("error", "파일을 읽을 수 없습니다: " + e.getMessage());
            errors.add(err(rel, 0, null, "파일을 읽을 수 없습니다: " + e.getMessage()));
        }
        node.put("children", children);
        return node;
    }

    private static Map<String, Object> err(String file, int line, String id, String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", file);
        m.put("line", line);
        m.put("requestId", id);
        m.put("message", msg);
        return m;
    }

    public static Map<String, Object> requestNode(RequestDef r) {
        Map<String, Object> n = new LinkedHashMap<>();
        n.put("type", "request");
        n.put("id", r.id);
        n.put("name", r.name);
        n.put("method", r.method);
        n.put("url", r.url);
        n.put("file", r.file);
        n.put("line", r.line);
        n.put("tags", r.tags);
        n.put("error", r.error);
        n.put("errorLine", r.errorLine);
        n.put("unsupported", r.unsupported);
        n.put("warnings", r.warnings);
        return n;
    }
}
