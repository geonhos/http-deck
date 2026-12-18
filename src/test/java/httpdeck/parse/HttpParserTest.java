package httpdeck.parse;

import static httpdeck.testing.Assert.*;

import httpdeck.testing.Test;
import java.nio.file.Files;
import java.nio.file.Path;

public class HttpParserTest {
    static final String SAMPLE = """
            @host = api.example.com

            ### 로그인 성공
            # @name login
            # @tag smoke auth
            # @expect status 200
            # @expect json $.token exists
            # @capture token = $.token
            POST https://{{host}}/auth/login
            Content-Type: application/json

            {"email": "{{email}}", "password": "{{password}}"}

            ### 내 정보 조회
            # @tag smoke
            GET https://{{host}}/me
            Authorization: Bearer {{token}}
            """;

    static ParsedFile parse(String text) {
        return HttpParser.parse("dir/a.http", text, Path.of("."));
    }

    @Test
    public void specSample() {
        ParsedFile f = parse(SAMPLE);
        eq(2, f.requests().size());
        eq("api.example.com", f.fileVars().get("host"));
        RequestDef a = f.requests().get(0);
        eq("dir/a.http#1", a.id);
        eq("login", a.name);
        eq("POST", a.method);
        eq("https://{{host}}/auth/login", a.url);
        eq(java.util.List.of("smoke", "auth"), a.tags);
        eq(2, a.expects.size());
        eq("token", a.captures.get(0).var());
        eq("$.token", a.captures.get(0).path());
        eq("Content-Type", a.headers.get(0)[0]);
        eq("application/json", a.headers.get(0)[1]);
        eq("{\"email\": \"{{email}}\", \"password\": \"{{password}}\"}", a.body);
        eq(9, a.line);
        RequestDef b = f.requests().get(1);
        eq("내 정보 조회", b.name);
        eq("GET", b.method);
        eq("", b.body);
        isTrue(b.error == null, "no error");
    }

    @Test
    public void fallbackNameDefaultMethodAndContinuation() {
        ParsedFile f = parse("""
                ###
                https://x.test/search
                    ?q=1
                    &page=2

                ###
                DELETE https://x.test/items/1 HTTP/1.1
                """);
        RequestDef r = f.requests().get(0);
        eq("a.http#1", r.name);
        eq("GET", r.method);
        eq("https://x.test/search?q=1&page=2", r.url);
        eq("a.http#2", f.requests().get(1).name);
        eq("https://x.test/items/1", f.requests().get(1).url);
    }

    @Test
    public void trailingBlankLinesAndCrlf() {
        String lf = "POST http://x/a\nA: b\n\nline1\nline2\n\n\n\n### next\nGET http://x/b\n";
        ParsedFile f1 = parse(lf);
        ParsedFile f2 = parse(lf.replace("\n", "\r\n"));
        eq("line1\nline2", f1.requests().get(0).body);
        eq(f1.requests().get(0).body, f2.requests().get(0).body);
        eq(f1.requests().get(1).url, f2.requests().get(1).url);
        eq("b", f2.requests().get(0).headers.get(0)[1]);
    }

    @Test
    public void handlersStrippedWithWarnings() {
        ParsedFile f = parse("""
                GET http://x/a

                > {%
                  client.global.set("t", response.body.token);
                %}
                >> out.json
                """);
        RequestDef r = f.requests().get(0);
        eq("", r.body);
        eq(2, r.warnings.size());
        contains(r.warnings.get(0), "미지원 스크립트");
        isTrue(r.error == null, "still runnable");
    }

    @Test
    public void bodyFile() throws Exception {
        Path dir = Files.createTempDirectory("hd");
        Files.writeString(dir.resolve("p.json"), "{\"a\":1}");
        ParsedFile f = HttpParser.parse("a.http", "POST http://x/a\n\n< ./p.json\n", dir);
        eq(dir.resolve("p.json").normalize(), f.requests().get(0).bodyFile);
        ParsedFile g = HttpParser.parse("a.http", "POST http://x/a\n\n< ./nope.json\n", dir);
        contains(g.requests().get(0).error, "nope.json");
    }

    @Test
    public void badExpectIsParseErrorWithLine() {
        ParsedFile f = parse("""
                ### ok
                GET http://x/a

                ### bad
                # @expect statuss 200
                GET http://x/b
                """);
        isTrue(f.requests().get(0).error == null, "first fine");
        RequestDef bad = f.requests().get(1);
        isTrue(bad.error != null, "error set");
        eq(5, bad.errorLine);
    }

    @Test
    public void unsupportedMethodAndNoRequestLine() {
        ParsedFile f = parse("""
                ### ws
                WEBSOCKET ws://x/socket

                ### lonely
                # @tag smoke
                """);
        isTrue(f.requests().get(0).unsupported, "websocket unsupported");
        contains(f.requests().get(1).error, "요청 줄");
    }

    @Test
    public void noRedirectAndCommentStyles() {
        ParsedFile f = parse("""
                // @no-redirect
                // just a comment
                # @tag a,b
                # @tag c
                GET http://x/r
                """);
        RequestDef r = f.requests().get(0);
        isTrue(r.noRedirect, "no redirect");
        eq(java.util.List.of("a", "b", "c"), r.tags);
    }

    @Test
    public void badHeaderIsError() {
        ParsedFile f = parse("GET http://x/a\nNotAHeader\n");
        contains(f.requests().get(0).error, "헤더");
    }

    @Test
    public void annotationsAfterRequestLineAreKept() {
        ParsedFile f = parse("""
                ### a
                GET http://x/a
                # @expect status 201
                # @tag late
                // @capture id = $.id
                Accept: */*
                """);
        var r = f.requests().get(0);
        eq(java.util.List.of("status 201"), r.expects);
        eq(java.util.List.of("late"), r.tags);
        eq(1, r.captures.size());
        eq(1, r.headers.size());
        eq(null, r.error);
    }

    @Test
    public void quotedBodyLineIsNotAHandler() {
        ParsedFile f = parse("""
                POST http://x/b
                Content-Type: text/plain

                line1
                > quoted text
                > ./handler.js
                """);
        var r = f.requests().get(0);
        eq("line1\n> quoted text", r.body);
        eq(1, r.warnings.size());
        contains(r.warnings.get(0), "handler.js");
    }
}
