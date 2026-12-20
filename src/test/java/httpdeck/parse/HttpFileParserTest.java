package httpdeck.parse;

import httpdeck.testing.Test;

import java.util.List;
import java.util.Map;

import static httpdeck.testing.Assert.assertContains;
import static httpdeck.testing.Assert.assertEquals;
import static httpdeck.testing.Assert.assertFalse;
import static httpdeck.testing.Assert.assertTrue;

public class HttpFileParserTest {
    private static final String SAMPLE = """
            @host = api.example.com
            @path = /v1

            ### 로그인 성공
            # @name login
            # @tag smoke auth
            # @tag extra smoke
            # @expect status 200
            # @expect json $.token exists
            # @capture token = $.token
            POST https://{{host}}/auth/login HTTP/1.1
            Content-Type: application/json

            {"email": "{{email}}",
             "password": "{{password}}"}



            ### 내 정보 조회
            // @tag smoke
            GET https://{{host}}/me
                ?a=1
                &b=2
            Authorization: Bearer {{token}}

            ###
            https://{{host}}/plain
            """;

    @Test
    public void parsesRequestsWithDirectives() {
        HttpFile f = HttpFileParser.parse("auth/login.http", SAMPLE);
        assertEquals(Map.of("host", "api.example.com", "path", "/v1"), f.vars());
        assertEquals(3, f.requests().size());
        assertTrue(f.errors().isEmpty(), "no errors: " + f.errors());

        RequestSpec login = f.requests().get(0);
        assertEquals("auth/login.http#1", login.id());
        assertEquals("login", login.name());
        assertEquals(11, login.line());
        assertEquals("POST", login.method());
        assertEquals("https://{{host}}/auth/login", login.url());
        assertEquals("HTTP/1.1", login.httpVersion());
        assertEquals(List.of("smoke", "auth", "extra"), login.tags());
        assertEquals(List.of(new Header("Content-Type", "application/json")), login.headers());
        assertEquals("{\"email\": \"{{email}}\",\n \"password\": \"{{password}}\"}", login.body());
        assertEquals(2, login.expects().size());
        assertEquals("status 200", login.expects().get(0).text());
        assertEquals("token", login.captures().get(0).var());
        assertEquals("$.token", login.captures().get(0).path().text());
        assertTrue(login.runnable(), "runnable");
        assertTrue(login.raw().startsWith("### 로그인 성공"), "raw starts at ###");
        assertTrue(login.raw().endsWith("\"{{password}}\"}"), "raw has no trailing blank lines");
    }

    @Test
    public void namesFallBackToTitleThenFileIndex() {
        HttpFile f = HttpFileParser.parse("auth/login.http", SAMPLE);
        assertEquals("내 정보 조회", f.requests().get(1).name());
        assertEquals("login.http#3", f.requests().get(2).name());
    }

    @Test
    public void urlContinuationAndCommentStyles() {
        RequestSpec me = HttpFileParser.parse("x.http", SAMPLE).requests().get(1);
        assertEquals("https://{{host}}/me?a=1&b=2", me.url());
        assertEquals(List.of("smoke"), me.tags());
        assertEquals(null, me.body());
    }

    @Test
    public void methodDefaultsToGet() {
        RequestSpec plain = HttpFileParser.parse("x.http", SAMPLE).requests().get(2);
        assertEquals("GET", plain.method());
        assertEquals("https://{{host}}/plain", plain.url());
    }

    @Test
    public void requestWithoutSeparatorAtFileStart() {
        HttpFile f = HttpFileParser.parse("a.http", "GET http://x/1\n\n### two\nGET http://x/2\n");
        assertEquals(2, f.requests().size());
        assertEquals("a.http#1", f.requests().get(0).name());
        assertEquals("two", f.requests().get(1).name());
        assertEquals(1, f.requests().get(0).line());
    }

    @Test
    public void bodyFileAndNoRedirect() {
        RequestSpec r = HttpFileParser.parse("a.http", "###\n# @no-redirect\nPOST http://x\n\n< ./data.json\n").requests().get(0);
        assertEquals("./data.json", r.bodyFile());
        assertEquals(null, r.body());
        assertTrue(r.noRedirect(), "no-redirect");
    }

    @Test
    public void headerWithoutColonIsParseErrorWithLine() {
        HttpFile f = HttpFileParser.parse("broken.http", "### ok\nGET http://x\n\n### bad\nGET http://x\nContent-Type json\n");
        assertTrue(f.requests().get(0).runnable(), "first request still runnable");
        RequestSpec bad = f.requests().get(1);
        assertFalse(bad.runnable(), "broken request not runnable");
        assertEquals(6, bad.error().line());
        assertEquals("broken.http", bad.error().file());
        assertContains(bad.error().message(), "헤더");
        assertEquals(List.of(bad.error()), f.errors());
    }

    @Test
    public void invalidExpectAndCaptureAreParseErrors() {
        HttpFile f = HttpFileParser.parse("a.http", "###\n# @expect status abc\nGET http://x\n\n###\n# @capture = nope\nGET http://x\n\n###\n# @expect json $.a == bare\nGET http://x\n");
        assertEquals(3, f.errors().size());
        assertEquals(2, f.errors().get(0).line());
        assertEquals(6, f.errors().get(1).line());
        assertEquals(10, f.errors().get(2).line());
        f.requests().forEach(r -> assertFalse(r.runnable(), r.id() + " not runnable"));
    }

    @Test
    public void unsupportedSyntax() {
        HttpFile f = HttpFileParser.parse("a.http", """
                ### handler
                GET http://x

                {"a": 1}

                > {%
                  client.global.set("x", 1);
                %}
                >> out.json

                ### ws
                WEBSOCKET ws://x/ws
                """);
        RequestSpec handler = f.requests().get(0);
        assertTrue(handler.runnable(), "handler request still runs");
        assertEquals("{\"a\": 1}", handler.body());
        assertEquals(2, handler.warnings().size());
        assertContains(handler.warnings().get(0), "미지원 스크립트");
        RequestSpec ws = f.requests().get(1);
        assertFalse(ws.runnable(), "websocket skipped");
        assertContains(ws.error().message(), "WEBSOCKET");
        assertTrue(f.errors().isEmpty(), "unsupported syntax is not a parse error");
    }

    @Test
    public void unknownMethodAndBadRequestLine() {
        HttpFile f = HttpFileParser.parse("a.http", "###\nFETCH http://x\n\n###\nGET http://x extra stuff\n");
        assertContains(f.requests().get(0).error().message(), "FETCH");
        assertFalse(f.requests().get(1).runnable(), "bad request line");
    }

    @Test
    public void directivesWithoutRequestLineAreReported() {
        HttpFile f = HttpFileParser.parse("a.http", "### only comments\n# @expect status 200\n\n### plain comment block\n# just a note\n");
        assertEquals(0, f.requests().size());
        assertEquals(1, f.errors().size());
        assertEquals(2, f.errors().get(0).line());
    }

    @Test
    public void unknownDirectiveIsWarning() {
        RequestSpec r = HttpFileParser.parse("a.http", "###\n# @expcet status 200\nGET http://x\n").requests().get(0);
        assertTrue(r.runnable(), "still runnable");
        assertContains(r.warnings().get(0), "@expcet");
    }

    @Test
    public void handlesCrlfAndBom() {
        HttpFile f = HttpFileParser.parse("a.http", "\uFEFF### a\r\nGET http://x\r\nAccept: */*\r\n\r\nbody\r\n");
        RequestSpec r = f.requests().get(0);
        assertEquals("a", r.name());
        assertEquals("body", r.body());
        assertEquals(List.of(new Header("Accept", "*/*")), r.headers());
    }
}
