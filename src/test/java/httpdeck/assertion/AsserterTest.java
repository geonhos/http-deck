package httpdeck.assertion;

import httpdeck.testing.Test;

import java.util.List;
import java.util.Map;

import static httpdeck.testing.Assert.assertContains;
import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertThrows;
import static httpdeck.testing.Assert.assertTrue;

public class AsserterTest {
    private static final ResponseData RESPONSE = new ResponseData(201,
            Map.of("content-type", List.of("application/json; charset=utf-8"), "X-Request-Id", List.of("abc")),
            "{\"items\":[{\"id\":10,\"name\":\"사과\"},{\"id\":11}],\"name\":\"bob\",\"total\":3,\"price\":12.5,\"ok\":true,\"nil\":null}",
            120);

    private static AssertionResult check(String text) {
        return new Asserter(RESPONSE).evaluate(Expectation.parse(text));
    }

    private static void passes(String text) {
        AssertionResult r = check(text);
        assertTrue(r.passed(), "expected pass: " + text + " (expected " + r.expected() + ", actual " + r.actual() + ")");
    }

    private static void fails(String text) {
        AssertionResult r = check(text);
        assertTrue(!r.passed(), "expected fail: " + text + " (actual " + r.actual() + ")");
    }

    @Test
    public void status() {
        passes("status 201");
        passes("status 2xx");
        fails("status 200");
        fails("status 4xx");
        AssertionResult r = check("status 200");
        assertEquals("200", r.expected());
        assertEquals("201", r.actual());
        assertEquals("2xx", check("status 2xx").expected());
    }

    @Test
    public void implicitStatus() {
        AssertionResult r = new Asserter(RESPONSE).evaluate(Expectation.implicitStatus());
        assertTrue(r.passed() && r.implicit(), "implicit pass");
        assertEquals("< 400", r.expected());
        AssertionResult bad = new Asserter(new ResponseData(404, Map.of(), "", 1)).evaluate(Expectation.implicitStatus());
        assertTrue(!bad.passed(), "404 fails implicit");
    }

    @Test
    public void headers() {
        passes("header Content-Type contains json");
        passes("header CONTENT-TYPE contains \"json\"");
        passes("header x-request-id exists");
        passes("header X-Nope not exists");
        passes("header X-Request-Id == \"abc\"");
        passes("header X-Request-Id == abc");
        fails("header X-Request-Id == \"abd\"");
        fails("header X-Nope exists");
        fails("header X-Request-Id not exists");
        assertEquals("(없음)", check("header X-Nope exists").actual());
        assertEquals("abc", check("header X-Request-Id exists").actual());
    }

    @Test
    public void jsonOperators() {
        passes("json $.items[0].id == 10");
        passes("json $.items[0].id == 10.0");
        passes("json $.items size == 2");
        passes("json $.name != \"admin\"");
        passes("json $.total > 2");
        passes("json $.total < 4");
        passes("json $.total >= 3");
        passes("json $.total <= 3");
        passes("json $.price > 12");
        passes("json $.items[0][\"name\"] contains \"사\"");
        passes("json $.items contains {\"id\": 11}");
        passes("json $.ok == true");
        passes("json $.nil == null");
        passes("json $.nil exists");
        passes("json $.missing not exists");
        fails("json $.items[0].id == 11");
        fails("json $.total > 3");
        fails("json $.name > 1");
        fails("json $.missing exists");
        fails("json $.missing == 1");
        fails("json $.items size == 3");
        fails("json $.name == \"admin\"");
    }

    @Test
    public void jsonExpectedAndActualText() {
        AssertionResult r = check("json $.items[0].id == 11");
        assertEquals("11", r.expected());
        assertEquals("10", r.actual());
        AssertionResult s = check("json $.items size == 3");
        assertEquals("size == 3", s.expected());
        assertEquals("2", s.actual());
        assertEquals("\"bob\"", check("json $.name != \"admin\"").actual());
        assertEquals("> 3", check("json $.total > 3").expected());
        assertEquals("(없음)", check("json $.missing == 1").actual());
    }

    @Test
    public void jsonOnNonJsonBodyFails() {
        AssertionResult r = new Asserter(new ResponseData(200, Map.of(), "plain", 1)).evaluate(Expectation.parse("json $.a exists"));
        assertTrue(!r.passed(), "non-JSON fails");
        assertEquals("(JSON 아님)", r.actual());
    }

    @Test
    public void bodyAndTime() {
        passes("body contains \"사과\"");
        passes("body contains bob");
        fails("body contains \"nothing\"");
        passes("time < 500");
        passes("time <= 120");
        fails("time < 120");
        AssertionResult t = check("time < 100");
        assertEquals("< 100", t.expected());
        assertEquals("120", t.actual());
    }

    @Test
    public void parseErrors() {
        for (String bad : List.of("status abc", "status", "header", "header X", "header X equals 1", "json", "json items exists",
                "json $.a == bare", "json $.a > \"x\"", "json $.a size", "body", "body == x", "time > 5", "time < x", "speed < 5")) {
            assertThrows(IllegalArgumentException.class, () -> Expectation.parse(bad));
        }
        assertContains(assertThrows(IllegalArgumentException.class, () -> Expectation.parse("json $.a == bare")).getMessage(), "JSON 리터럴");
    }
}
