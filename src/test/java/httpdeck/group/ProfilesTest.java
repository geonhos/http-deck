package httpdeck.group;

import httpdeck.group.Profiles.ProfileException;
import httpdeck.group.Profiles.Profile;
import httpdeck.parse.RequestSpec;
import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static httpdeck.testing.Assert.assertContains;
import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertThrows;
import static httpdeck.testing.Assert.assertTrue;

public class ProfilesTest {
    private static Path workspace(String profilesJson) throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("a.http"), "### a\nGET http://x/a\n");
        TestSupport.write(dir.resolve("member/list.http"), "### list\nGET http://x/l\n");
        TestSupport.write(dir.resolve("member/slow.http"), "### slow\nGET http://x/s\n");
        TestSupport.write(dir.resolve("member/deep/d.http"), "### d\nGET http://x/d\n");
        TestSupport.write(dir.resolve("order/create.http"), "### c\nGET http://x/c\n");
        TestSupport.write(dir.resolve("order/cancel.http"), "### x\nGET http://x/x\n");
        if (profilesJson != null) {
            TestSupport.write(dir.resolve(Profiles.FILE), profilesJson);
        }
        return dir;
    }

    private static List<String> select(String json, String name) throws Exception {
        Path dir = workspace(json);
        return Profiles.load(dir).get(name).select(Workspace.load(dir)).stream().map(RequestSpec::id).toList();
    }

    private static String loadError(String json) throws Exception {
        Path dir = workspace(json);
        return assertThrows(ProfileException.class, () -> Profiles.load(dir)).getMessage();
    }

    @Test
    public void missingFileMeansNoProfilesAndFieldsAreOptional() throws Exception {
        assertEquals(List.of(), Profiles.load(workspace(null)).names());
        Path dir = workspace("{\"p\": {}, \"q\": {\"env\": \"dev\", \"vars\": {\"k\": \"v\"}}}");
        Profiles profiles = Profiles.load(dir);
        assertEquals(List.of("p", "q"), profiles.names());
        Profile p = profiles.get("p");
        assertEquals(null, p.env());
        assertEquals(6, p.select(Workspace.load(dir)).size(), "no include = all requests");
        assertEquals("dev", profiles.get("q").env());
        assertEquals(Map.of("k", "v"), profiles.get("q").vars());
        assertEquals(null, profiles.get("nope"));
    }

    @Test
    public void invalidFilesAreReportedWithFileName() throws Exception {
        for (String json : List.of("{bad", "[]", "{\"p\": 1}", "{\"p\": {\"env\": 3}}", "{\"p\": {\"vars\": []}}",
                "{\"p\": {\"include\": \"member/\"}}", "{\"p\": {\"include\": [1]}}", "{\"p\": {\"typo\": 1}}")) {
            assertTrue(loadError(json).startsWith(Profiles.FILE + ": "), "message for " + json + ": " + loadError(json));
        }
        String m = loadError("{\"p\": {\"vars\": {\"port\": 8080}}}");
        assertContains(m, "'p'");
        assertContains(m, "vars.port");
        assertContains(m, "문자열");
    }

    @Test
    public void absoluteAndParentPathsAreRejected() throws Exception {
        for (String field : List.of("include", "exclude")) {
            for (String path : List.of("/etc/x.http", "../x.http", "member/../x.http", "..", "C:/x.http", "member\\\\a.http")) {
                String m = loadError("{\"p\": {\"" + field + "\": [\"" + path + "\"]}}");
                assertContains(m, field);
            }
        }
    }

    @Test
    public void unmatchedPathsAreErrors() throws Exception {
        for (String json : List.of("{\"p\": {\"include\": [\"memebr/\"]}}", "{\"p\": {\"include\": [\"member/nope.http\"]}}",
                "{\"p\": {\"exclude\": [\"member/list.http/\"]}}", "{\"p\": {\"include\": [\"member/list\"]}}")) {
            Path dir = workspace(json);
            Profile p = Profiles.load(dir).get("p");
            ProfileException e = assertThrows(ProfileException.class, () -> p.select(Workspace.load(dir)));
            assertContains(e.getMessage(), Profiles.FILE);
            assertContains(e.getMessage(), "'p'");
        }
    }

    @Test
    public void includeFoldersAndFilesInTreeOrder() throws Exception {
        assertEquals(List.of("member/deep/d.http#1", "member/list.http#1", "member/slow.http#1", "order/create.http#1"),
                select("{\"p\": {\"include\": [\"order/create.http\", \"member/\"]}}", "p"));
        assertEquals(select("{\"p\": {\"include\": [\"member/\"]}}", "p"),
                select("{\"p\": {\"include\": [\"member\"]}}", "p"), "folder without trailing slash");
        assertEquals(List.of("member/deep/d.http#1"), select("{\"p\": {\"include\": [\"./member/deep/\"]}}", "p"));
    }

    @Test
    public void excludeWinsOverInclude() throws Exception {
        assertEquals(List.of("member/deep/d.http#1", "member/list.http#1"),
                select("{\"p\": {\"include\": [\"member/\"], \"exclude\": [\"member/slow.http\"]}}", "p"));
        assertEquals(List.of("member/list.http#1", "member/slow.http#1", "order/create.http#1"),
                select("{\"p\": {\"include\": [\"member/\", \"order/create.http\"], \"exclude\": [\"member/deep\"]}}", "p"));
        assertEquals(List.of("order/cancel.http#1", "order/create.http#1", "a.http#1"),
                select("{\"p\": {\"exclude\": [\"member/\"]}}", "p"), "exclude alone removes from all");
        assertEquals(List.of(), select("{\"p\": {\"include\": [\"member/slow.http\"], \"exclude\": [\"member/\"]}}", "p"));
    }

    @Test
    public void folderPathsDoNotMatchSiblingWithSamePrefix() throws Exception {
        Path dir = workspace(null);
        TestSupport.write(dir.resolve("members/m.http"), "### m\nGET http://x/m\n");
        for (String path : List.of("member/", "member")) {
            TestSupport.write(dir.resolve(Profiles.FILE), "{\"p\": {\"include\": [\"" + path + "\"]}}");
            List<String> ids = Profiles.load(dir).get("p").select(Workspace.load(dir)).stream().map(RequestSpec::id).toList();
            assertEquals(List.of("member/deep/d.http#1", "member/list.http#1", "member/slow.http#1"), ids, path);
        }
        TestSupport.write(dir.resolve(Profiles.FILE), "{\"p\": {\"exclude\": [\"member\"]}}");
        assertTrue(Profiles.load(dir).get("p").select(Workspace.load(dir)).stream().anyMatch(r -> r.file().equals("members/m.http")),
                "exclude member does not drop members/");
    }

    @Test
    public void pathErrorMessagesAreSpecific() throws Exception {
        assertContains(loadError("{\"p\": {\"include\": [\"./\"]}}"), "비어 있습니다");
        assertContains(loadError("{\"p\": {\"include\": [\"member\\\\a.http\"]}}"), "역슬래시");
        assertContains(loadError("{\"p\": {\"include\": [\"/a.http\"]}}"), "절대 경로");
    }

    @Test
    public void overridesWinOverProfileVars() throws Exception {
        Path dir = workspace("{\"p\": {\"vars\": {\"a\": \"1\", \"b\": \"2\"}}}");
        Profile p = Profiles.load(dir).get("p");
        assertEquals(Map.of("a", "1", "b", "cli", "c", "3"), p.varsWith(Map.of("b", "cli", "c", "3")));
        assertEquals(Map.of("a", "1", "b", "2"), p.vars(), "profile itself unchanged");
    }
}
