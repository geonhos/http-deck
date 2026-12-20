package httpdeck.group;

import httpdeck.parse.RequestSpec;
import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertTrue;

public class WorkspaceTest {
    @Test
    public void scansTreeInOrderSkippingDotFoldersAndRestFiles() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("z.http"), "### z\n# @tag b\nGET http://x/z\n");
        TestSupport.write(dir.resolve("a.http"), "### a1\n# @tag a\nGET http://x/a1\n\n### a2\n# @capture tok = $.t\nGET http://x/a2\n");
        TestSupport.write(dir.resolve("b/inner.http"), "### inner\n# @tag a b\nGET http://x/inner\n");
        TestSupport.write(dir.resolve("a-dir/deep/d.http"), "GET http://x/d\n");
        TestSupport.write(dir.resolve("other.rest"), "GET http://x/rest\n");
        TestSupport.write(dir.resolve(".hidden/h.http"), "GET http://x/hidden\n");
        TestSupport.write(dir.resolve(".httpdeck/runs/x.http"), "GET http://x/hidden\n");
        TestSupport.write(dir.resolve("empty/readme.txt"), "nothing\n");

        Workspace ws = Workspace.load(dir);
        List<String> ids = ws.requests().stream().map(RequestSpec::id).toList();
        assertEquals(List.of("a-dir/deep/d.http#1", "b/inner.http#1", "a.http#1", "a.http#2", "z.http#1"), ids);
        assertEquals(List.of("a-dir", "b"), ws.tree().folders().stream().map(Folder::name).toList());
        assertEquals("a-dir/deep", ws.tree().folders().get(0).folders().get(0).path());
        assertEquals(List.of("a", "b"), ws.tags());
        assertEquals(Set.of("tok"), ws.captureVars());
        assertEquals(List.of("b/inner.http#1", "a.http#1"),
                ws.withAnyTag(List.of("a")).stream().map(RequestSpec::id).toList());
        assertEquals(3, ws.withAnyTag(List.of("a", "b")).size());
        assertEquals(List.of("b/inner.http#1", "z.http#1"),
                ws.inTreeOrder(List.of("z.http#1", "nope#1", "b/inner.http#1")).stream().map(RequestSpec::id).toList());
        assertTrue(!ws.isEmpty(), "not empty");
    }

    @Test
    public void emptyFolder() throws Exception {
        Workspace ws = Workspace.load(TestSupport.tempDir());
        assertTrue(ws.isEmpty(), "empty");
        assertEquals(0, ws.requests().size());
    }

    @Test
    public void parseErrorsAreCollected() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("broken.http"), "### ok\nGET http://x\n\n### bad\nGET http://x\nno colon\n");
        Workspace ws = Workspace.load(dir);
        assertEquals(1, ws.parseErrors().size());
        assertEquals("broken.http:6", ws.parseErrors().get(0).file() + ":" + ws.parseErrors().get(0).line());
        assertTrue(ws.request("broken.http#1").runnable(), "sibling runnable");
    }
}
