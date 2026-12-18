package httpdeck.tests;

import httpdeck.assertion.Asserter;
import httpdeck.assertion.Expectation;

import java.util.List;

import static httpdeck.testing.Check.contains;
import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.isTrue;
import static httpdeck.testing.Check.notContains;
import static httpdeck.testing.Check.throwsA;

public class AsserterTest {
    private static final String BODY = "{\"name\":\"catalog\",\"total\":3,\"ok\":true,\"items\":[{\"id\":10,\"name\":\"apple\"},"
            + "{\"id\":11,\"name\":\"banana\"},{\"id\":12,\"name\":\"cherry\"}],\"tags\":[\"a\",\"b\"]}";
    private static final Asserter.Response R = new Asserter.Response(200,
            List.of(new String[]{"Content-Type", "application/json; charset=utf-8"}, new String[]{"X-Request-Id", "abc"}),
            BODY, 120);

    private static Asserter.Result check(String expect) {
        return Asserter.evaluate(Expectation.parse(expect), R);
    }

    private static void pass(String expect) {
        Asserter.Result r = check(expect);
        isTrue(r.passed(), "should pass: " + expect + " (expected " + r.expected() + ", actual " + r.actual() + ")");
    }

    private static void fail(String expect) {
        Asserter.Result r = check(expect);
        isTrue(!r.passed(), "should fail: " + expect + " (actual " + r.actual() + ")");
    }

    public void testStatus() {
        pass("status 200");
        pass("status 2xx");
        fail("status 201");
        fail("status 4xx");
        eq("200", check("status 201").actual());
        eq("201", check("status 201").expected());
    }

    public void testHeader() {
        pass("header content-type contains json");
        pass("header Content-Type contains \"json\"");
        pass("header X-Request-Id exists");
        pass("header X-Missing not exists");
        pass("header x-request-id == \"abc\"");
        pass("header x-request-id == abc");
        fail("header X-Request-Id not exists");
        fail("header X-Missing exists");
        fail("header X-Request-Id == \"zzz\"");
        Asserter.Result r = check("header X-Missing exists");
        eq("존재", r.expected());
        eq("(없음)", r.actual());
    }

    public void testJsonOperators() {
        pass("json $.items[0].id == 10");
        pass("json $.items size == 3");
        pass("json $.name != \"admin\"");
        pass("json $.total > 2");
        pass("json $.total >= 3");
        pass("json $.total < 4");
        pass("json $.total <= 3");
        pass("json $.name contains \"cat\"");
        pass("json $.tags contains \"a\"");
        pass("json $.items[1][\"name\"] == \"banana\"");
        pass("json $.ok == true");
        pass("json $.missing not exists");
        pass("json $.items exists");
        fail("json $.items[0].id == 11");
        fail("json $.items size == 2");
        fail("json $.name != \"catalog\"");
        fail("json $.total > 3");
        fail("json $.total < 3");
        fail("json $.missing exists");
        fail("json $.missing == 1");
        fail("json $.tags contains \"z\"");
        Asserter.Result r = check("json $.items size == 2");
        eq("size == 2", r.expected());
        eq("size 3", r.actual());
        Asserter.Result r2 = check("json $.items[0].id == 11");
        eq("11", r2.expected());
        eq("10", r2.actual());
        eq("(없음)", check("json $.missing == 1").actual());
    }

    public void testJsonOnNonJsonBody() {
        Asserter.Response text = new Asserter.Response(200, List.of(), "plain", 1);
        Asserter.Result r = Asserter.evaluate(Expectation.parse("json $.a exists"), text);
        isTrue(!r.passed(), "fails");
        contains(r.actual(), "JSON 아님");
    }

    public void testBodyAndTime() {
        pass("body contains \"banana\"");
        fail("body contains \"durian\"");
        pass("time < 500");
        pass("time <= 120");
        fail("time < 120");
        eq("120ms", check("time < 100").actual());
        eq("< 100ms", check("time < 100").expected());
    }

    public void testImplicitExpectation() {
        List<Asserter.Result> rs = Asserter.evaluateAll(List.of(), R);
        eq(1, rs.size());
        isTrue(rs.getFirst().implicit(), "implicit");
        isTrue(rs.getFirst().passed(), "200 < 400");
        Asserter.Response bad = new Asserter.Response(404, List.of(), "", 1);
        Asserter.Result r = Asserter.evaluateAll(List.of(), bad).getFirst();
        isTrue(!r.passed(), "404 fails implicit");
        eq("404", r.actual());
    }

    public void testInvalidExpectations() {
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("status abc"));
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("json $.a == admin"));
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("json $.a"));
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("json $.a ~= 1"));
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("json $.a size == \"x\""));
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("time > 5"));
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("header X"));
        throwsA(IllegalArgumentException.class, () -> Expectation.parse("cookie a exists"));
    }

    public void testActualIsMaskedBeforeItIsShortened() {
        String secret = "hunter2-SECRET-9f3a";
        String body = "x".repeat(495) + secret;
        Asserter.Response r = new Asserter.Response(200, List.<String[]>of(new String[]{"X-Key", "y".repeat(495) + secret}), body, 1);
        httpdeck.env.Masker m = new httpdeck.env.Masker(List.of(secret));
        for (String expect : List.of("body contains \"nope\"", "header X-Key contains nope", "json $ exists")) {
            Asserter.Result res = Asserter.evaluateAll(List.of(Expectation.parse(expect)), r, m::mask).getFirst();
            notContains(res.actual(), "hunter");
        }
    }
}
