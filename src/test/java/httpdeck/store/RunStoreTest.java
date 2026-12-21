package httpdeck.store;

import httpdeck.assertion.AssertionResult;
import httpdeck.env.Masker;
import httpdeck.json.Json;
import httpdeck.parse.Header;
import httpdeck.testing.Test;
import httpdeck.testing.TestSupport;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static httpdeck.testing.Assert.assertContains;
import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertFalse;
import static httpdeck.testing.Assert.assertNotContains;
import static httpdeck.testing.Assert.assertThrows;
import static httpdeck.testing.Assert.assertTrue;

public class RunStoreTest {
    private static RunRecord record(String id, String env, Instant at, String... statuses) {
        RunRecord rec = new RunRecord();
        rec.id = id;
        rec.env = env;
        rec.scope = "전체";
        rec.startedAt = at;
        rec.state = RunRecord.DONE;
        for (int i = 0; i < statuses.length; i++) {
            ResultEntry e = new ResultEntry();
            e.index = i;
            e.requestId = "a.http#" + (i + 1);
            e.name = "r" + i;
            e.file = "a.http";
            e.line = i + 1;
            e.status = statuses[i];
            rec.results.add(e);
        }
        return rec;
    }

    @Test
    public void saveLoadRoundTrip() throws Exception {
        Path dir = TestSupport.tempDir();
        RunStore store = new RunStore(dir);
        RunRecord rec = record("20260101-000000-abcdef", "dev", Instant.parse("2026-01-01T00:00:00.123Z"), "fail");
        ResultEntry e = rec.results.get(0);
        e.request = new SentRequest("POST", "http://x", List.of(new Header("A", "b")), "{}");
        e.response = new ReceivedResponse(500, List.of(new Header("C", "d")), "oops", true);
        e.timeMs = 12L;
        e.assertions.add(new AssertionResult("status 200", false, false, "200", "500"));
        e.warnings.add("w");
        e.note = "메모";
        Path file = store.save(rec);
        assertEquals(dir.resolve(".httpdeck/runs/20260101-000000-abcdef.json"), file);

        RunStore reopened = new RunStore(dir);
        RunRecord loaded = reopened.load(rec.id);
        assertEquals(rec.toJson(), loaded.toJson());
        assertEquals(1, reopened.list().size());
        assertEquals(null, reopened.load("../../etc/passwd"));
        assertEquals(null, reopened.load("20990101-000000-000000"));
    }

    @Test
    public void profileAndOverrideNamesRoundTripAndAreOptional() throws Exception {
        Path dir = TestSupport.tempDir();
        RunStore store = new RunStore(dir);
        RunRecord plain = record("20260101-000000-000001", "dev", Instant.parse("2026-01-01T00:00:00Z"), "pass");
        RunRecord full = record("20260101-000000-000002", "dev", Instant.parse("2026-01-01T00:00:01Z"), "pass");
        full.profile = "member-dev";
        full.overrideNames = List.of("who", "n");
        store.save(plain);
        store.save(full);
        String plainText = TestSupport.read(dir.resolve(".httpdeck/runs/" + plain.id + ".json"));
        assertNotContains(plainText, "\"profile\"");
        assertNotContains(plainText, "overrideNames");
        RunStore reopened = new RunStore(dir);
        assertEquals(null, reopened.load(plain.id).profile);
        assertEquals(List.of(), reopened.load(plain.id).overrideNames);
        assertEquals("member-dev", reopened.load(full.id).profile);
        assertEquals(List.of("who", "n"), reopened.load(full.id).overrideNames);
        assertEquals(full.toJson(), reopened.load(full.id).toJson());
    }

    /** A planted record whose id is not its file name must not be listed, loaded or used as a save path. */
    @Test
    public void rejectsRecordsWhoseIdIsNotTheirFileName() throws Exception {
        Path dir = TestSupport.tempDir().resolve("ws");
        Path runs = dir.resolve(".httpdeck/runs");
        RunRecord escaping = record("../../escaped", "dev", Instant.parse("2026-12-01T12:00:00Z"), "pass");
        TestSupport.write(runs.resolve("20261201-120000-abcdef.json"), Json.pretty(escaping.toJson()));
        RunRecord other = record("20261201-120000-000001", "dev", Instant.parse("2026-12-01T12:00:00Z"), "pass");
        TestSupport.write(runs.resolve("20261201-120000-000002.json"), Json.pretty(other.toJson()));

        RunStore store = new RunStore(dir);
        assertEquals(List.of(), store.list());
        assertEquals(null, store.load("20261201-120000-abcdef"));
        assertEquals(null, store.load("20261201-120000-000002"));
        assertThrows(IOException.class, () -> store.save(escaping));
        assertFalse(Files.exists(dir.resolve("escaped.json")), "nothing written outside the runs folder");
        assertFalse(Files.exists(dir.getParent().resolve("escaped.json")), "nothing written outside the workspace");
        assertEquals(List.of(), store.list());
    }

    /** A run left "running" by a process that ended mid-run reads back as stopped, its pending requests as skipped. */
    @Test
    public void staleRunningRecordLoadsAsStopped() throws Exception {
        Path dir = TestSupport.tempDir();
        RunRecord rec = record("20260101-000000-00000a", "dev", Instant.parse("2026-01-01T00:00:00Z"), "pass", "pending", "pending");
        rec.state = RunRecord.RUNNING;
        new RunStore(dir).save(rec);

        RunStore next = new RunStore(dir);
        assertEquals(RunRecord.STOPPED, next.summary(rec.id).state());
        RunRecord loaded = next.load(rec.id);
        assertEquals(RunRecord.STOPPED, loaded.state);
        assertEquals(List.of("pass", "skipped", "skipped"), loaded.results.stream().map(r -> r.status).toList());
        assertEquals(null, loaded.results.get(0).error);
        assertContains(loaded.results.get(1).error, "종료");
    }

    @Test
    public void runIdFormat() {
        assertTrue(RunStore.newRunId(Instant.now()).matches("\\d{8}-\\d{6}-[0-9a-f]{6}"), "run id format");
    }

    @Test
    @SuppressWarnings("unchecked")
    public void comparesWithPreviousRunOfSameEnv() throws Exception {
        RunStore store = new RunStore(TestSupport.tempDir());
        Instant t = Instant.parse("2026-01-01T00:00:00Z");
        store.save(record("20260101-000000-000001", "dev", t, "pass", "fail", "pass", "error"));
        store.save(record("20260101-000000-000002", "prod", t.plusMillis(5), "fail", "pass", "fail", "pass"));
        RunRecord running = record("20260101-000000-000003", "dev", t.plusMillis(9), "pass", "pass", "pass", "pass");
        running.state = RunRecord.RUNNING;
        store.save(running);
        RunRecord now = record("20260101-000000-000004", "dev", t.plusMillis(10), "fail", "pass", "error", "pass");
        store.save(now);

        Map<String, Object> c = store.comparison(now);
        assertEquals("20260101-000000-000001", c.get("previousRunId"));
        assertEquals(Map.of("a.http#1", "newFail", "a.http#2", "recovered", "a.http#3", "newFail", "a.http#4", "recovered"),
                (Map<String, Object>) c.get("byRequest"));

        RunRecord first = store.load("20260101-000000-000001");
        Map<String, Object> none = store.comparison(first);
        assertEquals(null, none.get("previousRunId"));
    }

    @Test
    public void lastResultsUseMostRecentRunContainingRequest() throws Exception {
        RunStore store = new RunStore(TestSupport.tempDir());
        Instant t = Instant.parse("2026-01-01T00:00:00Z");
        store.save(record("20260101-000000-000001", "dev", t, "pass", "fail"));
        RunRecord later = record("20260101-000000-000002", "prod", t.plusSeconds(1), "error");
        store.save(later);
        Map<String, Map<String, Object>> last = store.lastResults();
        assertEquals(Json.obj("status", "error", "runId", "20260101-000000-000002", "index", 0L), last.get("a.http#1"));
        assertEquals(Json.obj("status", "fail", "runId", "20260101-000000-000001", "index", 1L), last.get("a.http#2"));
    }

    @Test
    public void reportEscapesAndIsSelfContained() throws Exception {
        RunRecord rec = record("20260101-000000-abcdef", "dev", Instant.now(), "fail", "pass");
        ResultEntry e = rec.results.get(0);
        e.name = "<script>alert(1)</script>";
        e.error = "a & b";
        e.assertions.add(new AssertionResult("json $.a == \"<b>\"", false, false, "\"<b>\"", "\"<i>\""));
        e.response = new ReceivedResponse(200, List.of(new Header("X", "<y>")), "{\"a\":\"<i>\"}", false);
        e.note = "메모 <u>강조</u>";
        String html = ReportWriter.write(rec, Json.obj("previousRunId", null, "byRequest", Map.of("a.http#1", "newFail")), Masker.NONE);
        assertTrue(!html.contains("<script>"), "script escaped");
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"), "name escaped");
        assertTrue(!html.contains("<u>") && html.contains("&lt;u&gt;"), "note escaped");
        assertTrue(html.contains("실패 목록") && html.contains("QA 메모") && html.contains("요청별 상세") && html.contains("새 실패"), "sections");
        assertTrue(!html.matches("(?s).*(src|href)=\"(https?:)?//.*"), "no external resources");
    }

    /** A body stored with secrets still escaped (e.g. by an older version) is masked again after pretty-printing. */
    @Test
    public void reportMasksPrettyPrintedBodies() {
        RunRecord rec = record("20260101-000000-abcdef", "dev", Instant.now(), "pass", "pass");
        rec.results.get(0).response = new ReceivedResponse(200, List.of(), "{\"p\":\"a\\/b-sec\\u0072et\"}", false);
        rec.results.get(1).response = new ReceivedResponse(200, List.of(), "{\"p\":\"p\\u00e4ssw\\u00f6r\\u0064\"}", false);
        String html = ReportWriter.write(rec, Json.obj("previousRunId", null, "byRequest", Map.of()),
                new Masker(List.of("a/b-secret", "pässwörd")));
        assertNotContains(html, "a/b-secret");
        assertNotContains(html, "pässwörd");
        assertContains(html, "&quot;p&quot;: &quot;***&quot;");
    }
}
