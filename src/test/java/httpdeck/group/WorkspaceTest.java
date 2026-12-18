package httpdeck.group;

import static httpdeck.testing.Assert.*;

import httpdeck.testing.Test;
import java.nio.file.Files;
import java.nio.file.Path;

public class WorkspaceTest {
    @Test
    public void symlinkLoopIsReadOnce() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-ws");
        Files.createDirectories(dir.resolve("a"));
        Files.writeString(dir.resolve("a/x.http"), "GET http://127.0.0.1:1/x\n");
        Files.createSymbolicLink(dir.resolve("a/back"), Path.of(".."));
        Workspace ws = Workspace.load(dir);
        eq(1, ws.requests().size());
        eq("a/x.http#1", ws.requests().get(0).id);
    }

    @Test
    public void nonLoopingSymlinkIsStillRead() throws Exception {
        Path dir = Files.createTempDirectory("httpdeck-ws");
        Files.createDirectories(dir.resolve("a"));
        Files.writeString(dir.resolve("a/x.http"), "GET http://127.0.0.1:1/x\n");
        Files.createSymbolicLink(dir.resolve("b"), Path.of("a"));
        Workspace ws = Workspace.load(dir);
        eq(java.util.List.of("a/x.http#1", "b/x.http#1"), ws.requests().stream().map(r -> r.id).toList());
    }
}
