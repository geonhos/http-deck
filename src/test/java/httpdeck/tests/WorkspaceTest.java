package httpdeck.tests;

import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.parse.RequestSpec;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.contains;
import static httpdeck.testing.Check.isTrue;
import static httpdeck.testing.Check.notContains;

public class WorkspaceTest {
    private static List<String> ids(List<RequestSpec> rs) {
        List<String> out = new ArrayList<>();
        for (RequestSpec r : rs) {
            out.add(r.id);
        }
        return out;
    }

    private static Path deck() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-ws");
        Files.createDirectories(dir.resolve("b-folder/sub"));
        Files.createDirectories(dir.resolve("a-folder"));
        Files.createDirectories(dir.resolve(".hidden"));
        Files.createDirectories(dir.resolve("empty"));
        Files.writeString(dir.resolve("z.http"), "### z\n# @tag t1\nGET http://x/z\n");
        Files.writeString(dir.resolve("a.rest"), "GET http://x/rest\n");
        Files.writeString(dir.resolve(".hidden/h.http"), "GET http://x/h\n");
        Files.writeString(dir.resolve("a-folder/2.http"), "### login\n# @capture token = $.t\nPOST http://x/login\n\n"
                + "### me\n# @tag t2\n@auth = Bearer {{token}}\nGET http://x/me\nAuthorization: {{auth}}\n");
        Files.writeString(dir.resolve("a-folder/1.http"), "### one\n# @tag t1 t2\nGET http://x/1\n");
        Files.writeString(dir.resolve("b-folder/sub/s.http"), "### s\nGET http://x/s?t={{token}}\n");
        return dir;
    }

    public void testTreeOrderAndFiles() throws Exception {
        Workspace ws = Workspace.load(deck());
        eq(List.of("a-folder/1.http#1", "a-folder/2.http#1", "a-folder/2.http#2", "b-folder/sub/s.http#1", "z.http#1"),
                ids(ws.requests));
        Map<String, Object> tree = Json.asMap(ws.treeJson().get("tree"));
        List<Object> children = Json.asList(tree.get("children"));
        eq(3, children.size(), "a-folder, b-folder, z.http (no hidden/empty folders, no .rest)");
        eq("a-folder", Json.asMap(children.get(0)).get("name"));
        eq("z.http", Json.asMap(children.get(2)).get("name"));
    }

    public void testTagsSelectionAndPaths() throws Exception {
        Workspace ws = Workspace.load(deck());
        eq(List.of("t1", "t2"), List.copyOf(ws.tags.keySet()));
        eq(List.of("a-folder/1.http#1", "a-folder/2.http#2", "z.http#1"), ids(ws.byTags(List.of("t1", "t2"))));
        eq(List.of("a-folder/1.http#1", "z.http#1"), ids(ws.byTags(List.of("t1"))));
        eq(List.of("a-folder/2.http#1", "a-folder/2.http#2"), ids(ws.byPath("a-folder/2.http")));
        eq(List.of("b-folder/sub/s.http#1"), ids(ws.byPath("b-folder")));
        eq(5, ws.resolve(Json.parse("{\"kind\":\"all\"}")).size());
        eq(List.of("z.http#1", "a-folder/1.http#1"), List.of("z.http#1", "a-folder/1.http#1"));
        eq(List.of("a-folder/1.http#1", "z.http#1"),
                ids(ws.resolve(Json.parse("{\"kind\":\"ids\",\"ids\":[\"z.http#1\",\"a-folder/1.http#1\",\"nope\"]}"))));
    }

    public void testCaptureDependenciesFollowFileVariables() throws Exception {
        Workspace ws = Workspace.load(deck());
        RequestSpec me = ws.byId.get("a-folder/2.http#2");
        isTrue(Workspace.usedVars(me).contains("token"), "token used through @auth file variable");
        List<String> order = ids(ws.requests);
        eq(List.of("a-folder/2.http#1", "a-folder/2.http#2"), ids(ws.withCaptureDependencies(List.of(me), order)));
        RequestSpec s = ws.byId.get("b-folder/sub/s.http#1");
        eq(List.of("a-folder/2.http#1", "b-folder/sub/s.http#1"), ids(ws.withCaptureDependencies(List.of(s), order)));
        RequestSpec z = ws.byId.get("z.http#1");
        eq(List.of("z.http#1"), ids(ws.withCaptureDependencies(List.of(z), order)));
    }

    public void testEmptyFolder() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-empty");
        Workspace ws = Workspace.load(dir);
        eq(0, ws.requests.size());
        eq(0L, ((Number) ws.treeJson().get("requestCount")).longValue());
        isTrue(ws.env.names().isEmpty(), "no envs");
        isTrue(!ws.env.hasPublicFile, "no env file");
    }

    public void testSecretsInParseErrorsAreMasked() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-mask");
        Files.writeString(dir.resolve("http-client.private.env.json"), "{\"dev\": {\"pw\": \"hunter2-SECRET\"}}");
        Files.writeString(dir.resolve("a.http"), "### hunter2-SECRET 이름\nGET http://x/\nbad header hunter2-SECRET\n"
                + "\n### 응답 저장\n# @expect body contains \"hunter2-SECRET\"\nGET http://x/\n\n>> out-hunter2-SECRET.json\n");
        Workspace ws = Workspace.load(dir);
        String tree = Json.stringify(ws.treeJson());
        notContains(tree, "hunter2-SECRET");
        contains(tree, "bad header ***");
        for (RequestSpec r : ws.requests) {
            notContains(r.name, "hunter2");
            notContains(String.join(" ", r.warnings), "hunter2");
            notContains(String.join(" ", r.expectSources), "hunter2");
            r.errors.forEach(p -> notContains(p.message(), "hunter2"));
        }
        ws.errors.forEach(p -> notContains(p.message(), "hunter2"));
    }
}
