package httpdeck.run;

import httpdeck.env.Environments;
import httpdeck.group.Workspace;
import httpdeck.parse.RequestSpec;
import httpdeck.store.RunRecord;
import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static httpdeck.testing.Assert.assertEquals;

public class RerunPlannerTest {
    @Test
    public void includesTransitiveCaptureProducers() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("flow.http"), """
                @auth = Bearer {{token}}

                ### old login (overridden by the later one)
                # @capture token = $.t
                GET http://x/old

                ### unrelated
                GET http://x/unrelated

                ### session
                # @capture session = $.s
                GET http://x/session

                ### login
                # @capture token = $.t
                GET http://x/login?s={{session}}

                ### me
                GET http://x/me
                Authorization: {{auth}}

                ### other failure
                GET http://x/other
                """);
        Workspace ws = Workspace.load(dir);
        List<RequestSpec> all = List.copyOf(ws.requests());
        RunRecord run = Runner.newRecord("dev", "all", all);
        String[] statuses = {"pass", "pass", "pass", "pass", "fail", "error"};
        for (int i = 0; i < statuses.length; i++) {
            run.results.get(i).status = statuses[i];
        }
        List<String> ids = RerunPlanner.plan(run, ws, Environments.load(dir)).stream().map(RequestSpec::id).toList();
        assertEquals(List.of("flow.http#3", "flow.http#4", "flow.http#5", "flow.http#6"), ids);
    }

    @Test
    public void followsEnvValuesToCaptureProducers() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {\"auth\": \"Bearer {{inner}}\"}}");
        TestSupport.write(dir.resolve("http-client.private.env.json"), "{\"$shared\": {\"inner\": \"{{token}}\"}}");
        TestSupport.write(dir.resolve("flow.http"), """
                ### login
                # @capture token = $.t
                GET http://x/login

                ### unrelated
                # @capture other = $.o
                GET http://x/unrelated

                ### me
                GET http://x/me
                Authorization: {{auth}}
                """);
        Workspace ws = Workspace.load(dir);
        RunRecord run = Runner.newRecord("dev", "all", List.copyOf(ws.requests()));
        String[] statuses = {"pass", "pass", "fail"};
        for (int i = 0; i < statuses.length; i++) {
            run.results.get(i).status = statuses[i];
        }
        List<String> ids = RerunPlanner.plan(run, ws, Environments.load(dir)).stream().map(RequestSpec::id).toList();
        assertEquals(List.of("flow.http#1", "flow.http#3"), ids);
    }

    @Test
    public void nothingFailedMeansEmptyPlan() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("a.http"), "GET http://x\n");
        Workspace ws = Workspace.load(dir);
        RunRecord run = Runner.newRecord(null, "all", List.copyOf(ws.requests()));
        run.results.get(0).status = "pass";
        assertEquals(0, RerunPlanner.plan(run, ws, Environments.load(dir)).size());
    }

    @Test
    public void followsProfileVarsToCaptureProducers() throws Exception {
        Path dir = TestSupport.tempDir();
        TestSupport.write(dir.resolve("http-client.env.json"), "{\"dev\": {}}");
        TestSupport.write(dir.resolve("flow.http"), """
                ### login
                # @capture token = $.t
                GET http://x/login

                ### me
                GET http://x/me
                Authorization: {{auth}}
                """);
        Workspace ws = Workspace.load(dir);
        RunRecord run = Runner.newRecord("dev", "all", List.copyOf(ws.requests()));
        run.results.get(0).status = "pass";
        run.results.get(1).status = "fail";
        Environments envs = Environments.load(dir);
        assertEquals(List.of("flow.http#2"), RerunPlanner.plan(run, ws, envs).stream().map(RequestSpec::id).toList());
        List<String> ids = RerunPlanner.plan(run, ws, envs, Map.of("auth", "Bearer {{token}}")).stream().map(RequestSpec::id).toList();
        assertEquals(List.of("flow.http#1", "flow.http#2"), ids);
    }
}
