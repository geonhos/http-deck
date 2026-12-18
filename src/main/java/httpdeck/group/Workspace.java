package httpdeck.group;

import httpdeck.env.EnvConfig;
import httpdeck.env.Masker;
import httpdeck.env.Resolver;
import httpdeck.json.Json;
import httpdeck.parse.HttpFileParser;
import httpdeck.parse.HttpFileParser.ParsedFile;
import httpdeck.parse.RequestSpec;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/** A loaded deck folder: files, requests in tree order, tags and environments. */
public final class Workspace {
    public final Path root;
    public final List<ParsedFile> files = new ArrayList<>();
    public final List<RequestSpec> requests = new ArrayList<>();
    public final Map<String, RequestSpec> byId = new LinkedHashMap<>();
    public final Map<String, List<String>> tags = new TreeMap<>();
    public final List<RequestSpec.Problem> errors = new ArrayList<>();
    public final EnvConfig env;
    public final Masker masker;
    private final Map<String, Object> tree;

    private Workspace(Path root) {
        this.root = root;
        this.env = EnvConfig.load(root);
        this.masker = new Masker(env.allSecretValues());
        this.tree = folder(root, "", root.getFileName() == null ? root.toString() : root.getFileName().toString());
        for (RequestSpec r : requests) {
            byId.put(r.id, r);
            for (String t : r.tags) {
                tags.computeIfAbsent(t, k -> new ArrayList<>()).add(r.id);
            }
        }
    }

    public static Workspace load(Path root) {
        return new Workspace(root.toAbsolutePath().normalize());
    }

    private Map<String, Object> folder(Path dir, String rel, String name) {
        List<Path> dirs = new ArrayList<>();
        List<Path> httpFiles = new ArrayList<>();
        try (Stream<Path> s = Files.list(dir)) {
            s.forEach(p -> {
                String n = p.getFileName().toString();
                if (n.startsWith(".")) {
                    return;
                }
                if (Files.isDirectory(p)) {
                    dirs.add(p);
                } else if (n.endsWith(".http") && Files.isRegularFile(p)) {
                    httpFiles.add(p);
                }
            });
        } catch (IOException e) {
            errors.add(new RequestSpec.Problem(rel.isEmpty() ? "." : rel, 0, "폴더를 읽을 수 없습니다: " + e.getMessage()));
        }
        Comparator<Path> byName = Comparator.comparing(p -> p.getFileName().toString());
        dirs.sort(byName);
        httpFiles.sort(byName);
        List<Object> children = new ArrayList<>();
        for (Path d : dirs) {
            String childRel = rel.isEmpty() ? d.getFileName().toString() : rel + "/" + d.getFileName();
            Map<String, Object> child = folder(d, childRel, d.getFileName().toString());
            if (((Number) child.get("count")).intValue() > 0 || hasFiles(child)) {
                children.add(child);
            }
        }
        for (Path f : httpFiles) {
            String fileRel = rel.isEmpty() ? f.getFileName().toString() : rel + "/" + f.getFileName();
            children.add(file(f, fileRel));
        }
        int count = 0;
        for (Object c : children) {
            count += ((Number) Json.asMap(c).get("count")).intValue();
        }
        return Json.obj("type", "folder", "name", name, "path", rel, "count", count, "children", children);
    }

    private static boolean hasFiles(Map<String, Object> folder) {
        for (Object c : Json.asList(folder.get("children"))) {
            Map<String, Object> m = Json.asMap(c);
            if ("file".equals(m.get("type")) || hasFiles(m)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, Object> file(Path f, String rel) {
        ParsedFile pf;
        try {
            String content = Files.readString(f, StandardCharsets.UTF_8);
            pf = HttpFileParser.parse(rel, f.getParent(), content);
        } catch (IOException e) {
            RequestSpec.Problem p = new RequestSpec.Problem(rel, 0, "파일을 읽을 수 없습니다: " + e.getMessage());
            pf = new HttpFileParser.ParsedFile(rel, List.of(), Map.of(), List.of(p));
        }
        pf = maskTexts(pf);
        files.add(pf);
        requests.addAll(pf.requests());
        errors.addAll(pf.errors());
        List<Object> children = new ArrayList<>();
        for (RequestSpec r : pf.requests()) {
            Map<String, Object> m = r.summaryJson();
            m.put("url", masker.mask(r.url));
            children.add(m);
        }
        List<Object> errs = new ArrayList<>();
        for (RequestSpec.Problem p : pf.errors()) {
            errs.add(p.toJson());
        }
        return Json.obj("type", "file", "name", f.getFileName().toString(), "path", rel,
                "count", pf.requests().size(), "errors", errs, "children", children);
    }

    /**
     * Masks secrets in text that is only shown, never sent: parse error messages quote the offending line, and a
     * {@code .http} file may contain a secret value written out literally. URL, headers and body stay unmasked
     * because they are sent; every place that shows them masks them itself.
     */
    private HttpFileParser.ParsedFile maskTexts(HttpFileParser.ParsedFile pf) {
        for (RequestSpec r : pf.requests()) {
            r.name = masker.mask(r.name);
            r.unsupported = masker.mask(r.unsupported);
            r.errors.replaceAll(this::maskProblem);
            r.warnings.replaceAll(masker::mask);
            r.expectSources.replaceAll(masker::mask);
        }
        List<RequestSpec.Problem> errs = new ArrayList<>();
        for (RequestSpec.Problem p : pf.errors()) {
            errs.add(maskProblem(p));
        }
        return new HttpFileParser.ParsedFile(pf.file(), pf.requests(), pf.fileVars(), errs);
    }

    private RequestSpec.Problem maskProblem(RequestSpec.Problem p) {
        return new RequestSpec.Problem(p.file(), p.line(), masker.mask(p.message()));
    }

    public Map<String, Object> treeJson() {
        List<Object> tagList = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : tags.entrySet()) {
            tagList.add(Json.obj("name", e.getKey(), "count", e.getValue().size()));
        }
        List<Object> errs = new ArrayList<>();
        for (RequestSpec.Problem p : errors) {
            errs.add(p.toJson());
        }
        return Json.obj("root", root.toString(), "tree", tree, "tags", tagList, "errors", errs,
                "requestCount", requests.size());
    }

    // ------------------------------------------------------------- selection

    /** Requests with any of the given tags, in tree order. Empty tags means all. */
    public List<RequestSpec> byTags(Collection<String> wanted) {
        if (wanted == null || wanted.isEmpty()) {
            return new ArrayList<>(requests);
        }
        List<RequestSpec> out = new ArrayList<>();
        for (RequestSpec r : requests) {
            for (String t : r.tags) {
                if (wanted.contains(t)) {
                    out.add(r);
                    break;
                }
            }
        }
        return out;
    }

    /** Requests under a folder or file path ("" is the whole deck), in tree order. */
    public List<RequestSpec> byPath(String path) {
        List<RequestSpec> out = new ArrayList<>();
        for (RequestSpec r : requests) {
            if (path == null || path.isEmpty() || r.file.equals(path) || r.file.startsWith(path + "/")) {
                out.add(r);
            }
        }
        return out;
    }

    /** Requests with the given ids, in tree order. Unknown ids are ignored. */
    public List<RequestSpec> byIds(Collection<String> ids) {
        Set<String> want = new HashSet<>(ids);
        List<RequestSpec> out = new ArrayList<>();
        for (RequestSpec r : requests) {
            if (want.contains(r.id)) {
                out.add(r);
            }
        }
        return out;
    }

    /**
     * Resolves a selection object: {@code {kind: all|ids|tags|path, ids, tags, path}}.
     * A bare list is treated as ids.
     */
    public List<RequestSpec> resolve(Object selection) {
        if (selection == null) {
            return new ArrayList<>(requests);
        }
        List<Object> list = Json.asList(selection);
        if (list != null) {
            return byIds(strings(list));
        }
        Map<String, Object> m = Json.asMap(selection);
        if (m == null) {
            throw new IllegalArgumentException("selection 형식이 잘못되었습니다");
        }
        String kind = Json.str(m, "kind");
        if (kind == null) {
            kind = m.containsKey("ids") ? "ids" : m.containsKey("tags") ? "tags" : m.containsKey("path") ? "path" : "all";
        }
        return switch (kind) {
            case "all" -> new ArrayList<>(requests);
            case "ids", "request" -> byIds(strings(Json.asList(m.get("ids"))));
            case "tags", "tag" -> byTags(strings(Json.asList(m.get("tags"))));
            case "path", "file", "folder" -> byPath(Json.str(m, "path"));
            default -> throw new IllegalArgumentException("알 수 없는 selection.kind: " + kind);
        };
    }

    private static List<String> strings(List<Object> l) {
        List<String> out = new ArrayList<>();
        if (l != null) {
            for (Object o : l) {
                if (o != null) {
                    out.add(String.valueOf(o));
                }
            }
        }
        return out;
    }

    // ------------------------------------------------------- capture graph

    /** Variables a request needs: placeholders in URL, headers, body, following file variables. */
    public static Set<String> usedVars(RequestSpec r) {
        Set<String> direct = new LinkedHashSet<>();
        direct.addAll(Resolver.referenced(r.url));
        for (RequestSpec.Header h : r.headers) {
            direct.addAll(Resolver.referenced(h.name()));
            direct.addAll(Resolver.referenced(h.value()));
        }
        direct.addAll(Resolver.referenced(r.body));
        Set<String> out = new LinkedHashSet<>();
        List<String> queue = new ArrayList<>(direct);
        while (!queue.isEmpty()) {
            String v = queue.removeFirst();
            if (!out.add(v)) {
                continue;
            }
            String fv = r.fileVars.get(v);
            if (fv != null) {
                queue.addAll(Resolver.referenced(fv));
            }
        }
        return out;
    }

    /** Every variable name that some request captures. */
    public Set<String> capturedVarNames() {
        Set<String> out = new LinkedHashSet<>();
        for (RequestSpec r : requests) {
            for (RequestSpec.Capture c : r.captures) {
                out.add(c.var());
            }
        }
        return out;
    }

    /**
     * Adds to {@code targets} the earlier requests whose {@code @capture} produces variables the targets use,
     * transitively. {@code order} is the original run order; producers are looked up there first, then in the
     * whole tree. Result is in tree order.
     */
    public List<RequestSpec> withCaptureDependencies(List<RequestSpec> targets, List<String> order) {
        List<String> runOrder = new ArrayList<>(order);
        for (RequestSpec r : requests) {
            if (!runOrder.contains(r.id)) {
                runOrder.add(r.id);
            }
        }
        Set<String> chosen = new LinkedHashSet<>();
        List<RequestSpec> queue = new ArrayList<>(targets);
        while (!queue.isEmpty()) {
            RequestSpec r = queue.removeFirst();
            if (!chosen.add(r.id)) {
                continue;
            }
            int pos = order.indexOf(r.id);
            if (pos < 0) {
                pos = runOrder.indexOf(r.id);
            }
            for (String v : usedVars(r)) {
                RequestSpec producer = producerBefore(v, order, pos);
                if (producer == null) {
                    producer = producerBefore(v, treeOrderIds(), treeOrderIds().indexOf(r.id));
                }
                if (producer != null && !chosen.contains(producer.id)) {
                    queue.add(producer);
                }
            }
        }
        return byIds(chosen);
    }

    private List<String> treeOrderIds() {
        List<String> ids = new ArrayList<>();
        for (RequestSpec r : requests) {
            ids.add(r.id);
        }
        return ids;
    }

    private RequestSpec producerBefore(String var, List<String> order, int pos) {
        for (int i = Math.min(pos, order.size()) - 1; i >= 0; i--) {
            RequestSpec cand = byId.get(order.get(i));
            if (cand == null) {
                continue;
            }
            for (RequestSpec.Capture c : cand.captures) {
                if (c.var().equals(var)) {
                    return cand;
                }
            }
        }
        return null;
    }
}
