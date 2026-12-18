package httpdeck.tests;

import httpdeck.parse.HttpFileParser;
import httpdeck.parse.RequestSpec;

import java.nio.file.Path;
import java.util.List;

import static httpdeck.testing.Check.contains;
import static httpdeck.testing.Check.eq;
import static httpdeck.testing.Check.isTrue;

public class ParserTest {
    private static List<RequestSpec> parse(String text) {
        return HttpFileParser.parse("dir/a.http", Path.of("."), text).requests();
    }

    public void testDesignExample() {
        String src = """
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
        HttpFileParser.ParsedFile f = HttpFileParser.parse("dir/a.http", Path.of("."), src);
        eq("api.example.com", f.fileVars().get("host"));
        List<RequestSpec> rs = f.requests();
        eq(2, rs.size());
        RequestSpec a = rs.get(0);
        eq("login", a.name);
        eq("dir/a.http#1", a.id);
        eq("POST", a.method);
        eq("https://{{host}}/auth/login", a.url);
        eq(List.of("smoke", "auth"), a.tags);
        eq(2, a.expects.size());
        eq("token", a.captures.get(0).var());
        eq("$.token", a.captures.get(0).path());
        eq("Content-Type", a.headers.get(0).name());
        eq("application/json", a.headers.get(0).value());
        eq("{\"email\": \"{{email}}\", \"password\": \"{{password}}\"}", a.body);
        eq(9, a.line);
        RequestSpec b = rs.get(1);
        eq("내 정보 조회", b.name);
        eq("GET", b.method);
        eq("", b.body);
        eq(List.of("smoke"), b.tags);
        isTrue(b.errors.isEmpty(), "no errors");
    }

    public void testDefaultNameAndMethodAndUrlContinuation() {
        List<RequestSpec> rs = parse("""
                https://example.com/items
                    ?page=1
                    &size=2
                Accept: */*

                ###
                // @tag t1
                // @tag t2 t1
                DELETE https://example.com/x HTTP/1.1
                """);
        eq(2, rs.size());
        eq("a.http#1", rs.get(0).name);
        eq("GET", rs.get(0).method);
        eq("https://example.com/items?page=1&size=2", rs.get(0).url);
        eq("a.http#2", rs.get(1).name);
        eq("DELETE", rs.get(1).method);
        eq("https://example.com/x", rs.get(1).url);
        eq(List.of("t1", "t2"), rs.get(1).tags);
    }

    public void testBodyTrailingBlankLinesRemovedAndHandlersWarned() {
        List<RequestSpec> rs = parse("""
                POST https://example.com
                Content-Type: text/plain

                line1

                line3


                > {%
                  client.global.set("a", 1);
                %}
                >> out.json
                ### next
                GET https://example.com
                > handler.js
                """);
        eq("line1\n\nline3", rs.get(0).body);
        eq(2, rs.get(0).warnings.size());
        contains(rs.get(0).warnings.get(0), "미지원 스크립트");
        contains(rs.get(0).warnings.get(1), "무시");
        isTrue(rs.get(0).runnable(), "handlers do not block running");
        eq(1, rs.get(1).warnings.size());
        contains(rs.get(1).warnings.get(0), "미지원 스크립트");
    }

    public void testParseErrorsCarryLineAndKeepOtherRequests() {
        List<RequestSpec> rs = parse("""
                ### ok
                GET https://example.com/ok

                ### bad
                # @expect status abc
                # @capture nope
                GET https://example.com/bad
                not a header line
                """);
        eq(2, rs.size());
        isTrue(rs.get(0).runnable(), "first request runnable");
        RequestSpec bad = rs.get(1);
        isTrue(!bad.runnable(), "bad not runnable");
        eq(3, bad.errors.size());
        eq(5, bad.errors.get(0).line());
        eq("dir/a.http:5", bad.errors.get(0).where());
        contains(bad.errors.get(0).message(), "@expect");
        eq(6, bad.errors.get(1).line());
        eq(8, bad.errors.get(2).line());
        contains(bad.errors.get(2).message(), "헤더");
    }

    public void testUnsupportedSyntax() {
        List<RequestSpec> rs = parse("""
                ### ws
                WEBSOCKET ws://localhost/ws

                ### auth
                GET https://example.com
                Authorization: Bearer {{$auth.token("x")}}
                """);
        contains(rs.get(0).unsupported, "WEBSOCKET");
        contains(rs.get(1).unsupported, "$auth.token");
        isTrue(!rs.get(1).runnable(), "not runnable");
    }

    public void testNoRedirectFileBodyAndMissingRequestLine() {
        List<RequestSpec> rs = parse("""
                ### a
                # @no-redirect
                POST https://example.com
                Content-Type: application/json

                < ./payload.json

                ### b
                # @expect status 200

                ###
                # just a comment block
                """);
        eq(2, rs.size());
        isTrue(rs.get(0).noRedirect, "no-redirect flag");
        eq("< ./payload.json", rs.get(0).body);
        contains(rs.get(1).errors.get(0).message(), "요청 줄");
    }

    public void testRestFilesAreNotTreatedSpecially() {
        // The parser is per file; the workspace only picks *.http. Here we only check comments with //.
        List<RequestSpec> rs = parse("// comment\nGET https://example.com\n");
        eq(1, rs.size());
    }

    public void testUrlWithoutSchemeOrMethodIsGet() {
        RequestSpec r = parse("api.example.com/users?id=1\n").getFirst();
        isTrue(r.errors.isEmpty(), "no parse error: " + r.errors);
        eq("GET", r.method);
        eq("api.example.com/users?id=1", r.url);
        RequestSpec h = parse("example.com:8080/x HTTP/1.1\n").getFirst();
        isTrue(h.errors.isEmpty(), "no parse error: " + h.errors);
        eq("example.com:8080/x", h.url);
        RequestSpec bad = parse("### x\nnot a request line\n").getFirst();
        isTrue(!bad.errors.isEmpty(), "garbage is still an error");
    }
}
