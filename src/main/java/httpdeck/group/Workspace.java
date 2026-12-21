package httpdeck.group;

import httpdeck.parse.Capture;
import httpdeck.parse.HttpFile;
import httpdeck.parse.HttpFileParser;
import httpdeck.parse.ParseError;
import httpdeck.parse.RequestSpec;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/** The scanned folder: tree, requests in tree order, tag index and parse errors. */
public final class Workspace {
    private final Path root;
    private final Folder tree;
    private final List<HttpFile> files = new ArrayList<>();
    private final Map<String, HttpFile> filesByPath = new HashMap<>();
    private final Map<String, RequestSpec> requests = new LinkedHashMap<>();
    private final Map<String, Integer> order = new HashMap<>();

    private Workspace(Path root) {
        this.root = root;
        this.tree = scan(root, "");
        collect(tree);
    }

    public static Workspace load(Path root) {
        return new Workspace(root.toAbsolutePath().normalize());
    }

    private Folder scan(Path dir, String rel) {
        List<Path> children;
        try (Stream<Path> s = Files.list(dir)) {
            children = s.sorted(Comparator.comparing(p -> p.getFileName().toString())).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<Folder> folders = new ArrayList<>();
        List<HttpFile> httpFiles = new ArrayList<>();
        for (Path child : children) {
            String name = child.getFileName().toString();
            if (name.startsWith(".")) {
                continue;
            }
            String childRel = rel.isEmpty() ? name : rel + "/" + name;
            if (Files.isDirectory(child)) {
                Folder f = scan(child, childRel);
                if (!f.folders().isEmpty() || !f.files().isEmpty()) {
                    folders.add(f);
                }
            } else if (name.endsWith(".http") && Files.isRegularFile(child)) {
                String content;
                try {
                    content = Files.readString(child, StandardCharsets.UTF_8);
                } catch (IOException e) {
                    httpFiles.add(new HttpFile(childRel, Map.of(), List.of(),
                            List.of(new ParseError(childRel, 1, "파일을 읽을 수 없습니다: " + e.getMessage()))));
                    continue;
                }
                httpFiles.add(HttpFileParser.parse(childRel, content));
            }
        }
        String name = rel.isEmpty() ? dir.getFileName() == null ? "" : dir.getFileName().toString() : rel.substring(rel.lastIndexOf('/') + 1);
        return new Folder(name, rel, List.copyOf(folders), List.copyOf(httpFiles));
    }

    private void collect(Folder folder) {
        for (Folder f : folder.folders()) {
            collect(f);
        }
        for (HttpFile file : folder.files()) {
            files.add(file);
            filesByPath.put(file.path(), file);
            for (RequestSpec r : file.requests()) {
                order.put(r.id(), requests.size());
                requests.put(r.id(), r);
            }
        }
    }

    public Path root() {
        return root;
    }

    public Folder tree() {
        return tree;
    }

    public boolean isEmpty() {
        return files.isEmpty();
    }

    /** All requests in tree order. */
    public Collection<RequestSpec> requests() {
        return requests.values();
    }

    public RequestSpec request(String id) {
        return requests.get(id);
    }

    public HttpFile file(String path) {
        return filesByPath.get(path);
    }

    /** A {@code < file} body that resolves outside the folder; nothing was read. */
    public static final class OutsideRootException extends IOException {
        OutsideRootException() {
            super("작업 폴더 밖의 파일이라 읽지 않았습니다");
        }
    }

    /**
     * Reads the {@code < file} body of a request. The path is relative to the request's .http file and, with symlinks
     * resolved, must stay inside the folder; otherwise {@link OutsideRootException} is thrown and nothing is read.
     */
    public byte[] readBodyFile(RequestSpec r) throws IOException {
        Path file = root.resolve(r.file()).getParent().resolve(r.bodyFile()).normalize();
        if (!file.startsWith(root)) {
            throw new OutsideRootException();
        }
        Path real = file.toRealPath();
        if (!real.startsWith(root.toRealPath())) {
            throw new OutsideRootException();
        }
        return Files.readAllBytes(real);
    }

    /** A body file's text for display: the UTF-8 text, or a placeholder if the bytes are not valid UTF-8. */
    public static String bodyText(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            return "(UTF-8이 아닌 본문, " + bytes.length + "바이트)";
        }
    }

    /** File variables of the file that holds the request. */
    public Map<String, String> fileVars(RequestSpec r) {
        HttpFile f = filesByPath.get(r.file());
        return f == null ? Map.of() : f.vars();
    }

    /** Position of a request in tree order, or -1. */
    public int orderOf(String id) {
        return order.getOrDefault(id, -1);
    }

    /** Known ids sorted by tree order; unknown ids are dropped. */
    public List<RequestSpec> inTreeOrder(Collection<String> ids) {
        return ids.stream().distinct().filter(requests::containsKey)
                .sorted(Comparator.comparingInt(this::orderOf)).map(requests::get).toList();
    }

    public List<String> tags() {
        Set<String> tags = new TreeSet<>();
        requests.values().forEach(r -> tags.addAll(r.tags()));
        return List.copyOf(tags);
    }

    /** Requests having at least one of the tags (OR). */
    public List<RequestSpec> withAnyTag(Collection<String> tags) {
        return requests.values().stream().filter(r -> r.tags().stream().anyMatch(tags::contains)).toList();
    }

    public List<ParseError> parseErrors() {
        List<ParseError> errors = new ArrayList<>();
        files.forEach(f -> errors.addAll(f.errors()));
        return errors;
    }

    /** Variable names some {@code @capture} supplies at run time. */
    public Set<String> captureVars() {
        Set<String> vars = new TreeSet<>();
        for (RequestSpec r : requests.values()) {
            for (Capture c : r.captures()) {
                vars.add(c.var());
            }
        }
        return vars;
    }
}
