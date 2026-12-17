package httpdeck.assertion;

import static httpdeck.testing.Assert.*;

import httpdeck.testing.Test;
import java.util.List;

public class AssertionTest {
    static final ResponseData RESP = new ResponseData(200,
            List.of(new String[] {"Content-Type", "application/json; charset=utf-8"}, new String[] {"X-Request-Id", "abc"}),
            "{\"items\":[{\"id\":10},{\"id\":11},{\"id\":12}],\"name\":\"kim\",\"ok\":true,\"price\":12.5,\"tags\":[\"a\",\"b\"]}",
            120);

    static AssertionResult check(String expr) {
        return Expectation.parse(expr).evaluate(RESP);
    }

    static void pass(String expr) { isTrue(check(expr).pass(), "should pass: " + expr + " -> " + check(expr)); }
    static void fail(String expr) { isFalse(check(expr).pass(), "should fail: " + expr); }

    @Test
    public void status() {
        pass("status 200");
        pass("status 2xx");
        fail("status 201");
        fail("status 4xx");
        eq("200", check("status 4xx").actual());
        eq("4xx", check("status 4xx").expected());
    }

    @Test
    public void headers() {
        pass("header content-type contains json");
        pass("header Content-Type contains \"json\"");
        pass("header X-Request-Id exists");
        pass("header X-Missing not exists");
        fail("header X-Missing exists");
        pass("header x-request-id == abc");
        fail("header x-request-id == abd");
    }

    @Test
    public void jsonOps() {
        pass("json $.items[0].id == 10");
        fail("json $.items[0].id == 11");
        pass("json $.items size == 3");
        fail("json $.items size == 2");
        pass("json $.name != \"admin\"");
        fail("json $.name != \"kim\"");
        pass("json $.price > 12");
        pass("json $.price >= 12.5");
        pass("json $.price < 13");
        pass("json $.price <= 12.5");
        fail("json $.price < 12");
        pass("json $.name contains \"ki\"");
        pass("json $.tags contains \"b\"");
        fail("json $.tags contains \"z\"");
        pass("json $.ok == true");
        pass("json $.nope not exists");
        fail("json $.nope exists");
        pass("json $[\"name\"] exists");
        eq("10", check("json $.items[0].id == 11").actual());
        eq("== 11", check("json $.items[0].id == 11").expected());
        eq("(없음)", check("json $.nope exists").actual());
    }

    @Test
    public void bodyAndTime() {
        pass("body contains \"kim\"");
        fail("body contains \"lee\"");
        pass("time < 500");
        fail("time < 100");
        pass("time <= 120");
    }

    @Test
    public void nonJsonBody() {
        AssertionResult r = Expectation.parse("json $.a exists").evaluate(new ResponseData(200, List.of(), "<html>", 1));
        isFalse(r.pass(), "not json");
        contains(r.actual(), "JSON");
    }

    @Test
    public void implicit() {
        AssertionResult r = Expectation.implicit().evaluate(RESP);
        isTrue(r.pass() && r.implicit(), "implicit pass");
        isFalse(Expectation.implicit().evaluate(new ResponseData(404, List.of(), "", 1)).pass(), "404 fails");
    }

    @Test
    public void parseErrors() {
        for (String bad : List.of("statuss 200", "status abc", "json items exists", "json $.a ==", "json $.a == abc",
                "time > 5", "header", "body has x", "json $.a size", "json $.a ~ 1")) {
            isTrue(throwsAny(() -> Expectation.parse(bad)) instanceof IllegalArgumentException, "should reject: " + bad);
        }
    }
}
