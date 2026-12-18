package httpdeck.parse;

import httpdeck.assertion.Expectation;
import httpdeck.json.JsonPath;
import httpdeck.parse.RequestSpec.Problem;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses the supported subset of the JetBrains HTTP Client format. */
public final class HttpFileParser {
    /** Result for one file. */
    public record ParsedFile(String file, List<RequestSpec> requests, Map<String, String> fileVars,
                             List<Problem> errors) {}

    private static final Set<String> METHODS = Set.of(
            "GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE", "CONNECT");
    private static final Set<String> UNSUPPORTED_METHODS = Set.of("WEBSOCKET", "GRPC", "GRAPHQL");
    private static final Pattern FILE_VAR = Pattern.compile("^@([A-Za-z_][\\w.-]*)\\s*=\\s*(.*)$");
    private static final Pattern REQUEST_LINE = Pattern.compile("^([A-Za-z]+)\\s+(\\S+)(?:\\s+(HTTP/\\S+))?\\s*$");
    private static final Pattern DIRECTIVE = Pattern.compile("^@([A-Za-z][\\w-]*)(?:\\s+(.*))?$");
    private static final Pattern CAPTURE = Pattern.compile("^([A-Za-z_][\\w.-]*)\\s*=\\s*(\\S.*)$");
    private static final Pattern HEADER = Pattern.compile("^([!#$%&'*+.^_`|~0-9A-Za-z-]+)\\s*:\\s?(.*)$");
    /** A URL without scheme, such as {@code api.example.com/x} or {@code localhost:8080}: http:// is added when sent. */
    private static final Pattern HOST_URL = Pattern.compile(
            "^(localhost|[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+)(:\\d+)?([/?#].*)?$");

    private HttpFileParser() {}

    /**
     * @param file    path relative to the deck root, with '/' separators
     * @param baseDir directory of the file, for {@code < ./path} bodies
     */
    public static ParsedFile parse(String file, Path baseDir, String content) {
        String[] lines = content.split("\r\n|\n|\r", -1);
        String fileName = file.contains("/") ? file.substring(file.lastIndexOf('/') + 1) : file;

        // Pass 1: file variables anywhere in the file (outside bodies is the common case; we accept any).
        Map<String, String> fileVars = new LinkedHashMap<>();
        List<Problem> fileErrors = new ArrayList<>();

        // Split into blocks at lines starting with ###.
        List<int[]> blocks = new ArrayList<>(); // [startLineIndex, endLineIndexExclusive]
        int start = 0;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith("###")) {
                blocks.add(new int[]{start, i});
                start = i;
            }
        }
        blocks.add(new int[]{start, lines.length});

        List<RequestSpec> requests = new ArrayList<>();
        int index = 0;
        for (int[] b : blocks) {
            RequestSpec r = parseBlock(file, baseDir, lines, b[0], b[1], fileVars);
            if (r == null) {
                continue;
            }
            index++;
            r.index = index;
            r.id = file + "#" + index;
            if (r.name == null || r.name.isBlank()) {
                r.name = fileName + "#" + index;
            }
            requests.add(r);
        }
        Map<String, String> vars = Map.copyOf(fileVars);
        for (RequestSpec r : requests) {
            r.fileVars = vars;
            fileErrors.addAll(r.errors);
        }
        return new ParsedFile(file, requests, fileVars, fileErrors);
    }

    private enum State { PRE, URL, HEADERS, BODY }

    private static RequestSpec parseBlock(String file, Path baseDir, String[] lines, int from, int to,
                                          Map<String, String> fileVars) {
        RequestSpec r = new RequestSpec();
        r.file = file;
        r.baseDir = baseDir;
        r.line = from + 1;
        boolean sawDirective = false;
        boolean sawRequestLine = false;
        State state = State.PRE;
        List<String> bodyLines = new ArrayList<>();
        int bodyStartLine = 0;

        for (int i = from; i < to; i++) {
            String text = lines[i];
            int ln = i + 1;
            if (i == from && text.startsWith("###")) {
                String title = text.substring(3).trim();
                if (!title.isEmpty()) {
                    r.name = title;
                }
                continue;
            }
            String t = text.trim();
            switch (state) {
                case PRE -> {
                    if (t.isEmpty()) {
                        continue;
                    }
                    Matcher fv = FILE_VAR.matcher(t);
                    if (fv.matches()) {
                        fileVars.put(fv.group(1), fv.group(2).trim());
                        continue;
                    }
                    if (isComment(t)) {
                        sawDirective |= directive(r, t, ln);
                        continue;
                    }
                    sawRequestLine = true;
                    requestLine(r, t, ln);
                    state = State.URL;
                }
                case URL, HEADERS -> {
                    if (state == State.URL && !text.isEmpty() && Character.isWhitespace(text.charAt(0))
                            && (t.startsWith("?") || t.startsWith("&"))) {
                        r.url = r.url + t;
                        continue;
                    }
                    state = State.HEADERS;
                    if (t.isEmpty()) {
                        state = State.BODY;
                        bodyStartLine = ln + 1;
                        continue;
                    }
                    if (isComment(t)) {
                        sawDirective |= directive(r, t, ln);
                        continue;
                    }
                    Matcher hm = HEADER.matcher(t);
                    if (hm.matches()) {
                        r.headers.add(new RequestSpec.Header(hm.group(1), hm.group(2).trim()));
                    } else if (t.startsWith("<") || t.startsWith(">")) {
                        // Body or handler right after headers without blank line: treat as body.
                        state = State.BODY;
                        bodyStartLine = ln;
                        bodyLines.add(text);
                    } else {
                        r.errors.add(new Problem(file, ln, "헤더 형식이 아닙니다('이름: 값'이어야 합니다): " + t));
                    }
                }
                case BODY -> bodyLines.add(text);
            }
        }

        if (!sawRequestLine) {
            if (sawDirective) {
                r.errors.add(new Problem(file, r.line, "요청 줄(METHOD URL)이 없습니다"));
                r.method = "";
                r.url = "";
                r.raw = joinLines(lines, from, to);
                return r;
            }
            return null;
        }

        r.body = cleanBody(r, bodyLines, bodyStartLine);
        r.raw = joinLines(lines, from, to).stripTrailing();
        if (r.raw.contains("$auth.token") || r.raw.contains("$auth.idToken")) {
            r.unsupported = "미지원 문법: $auth.token";
        }
        return r;
    }

    private static boolean isComment(String t) {
        return t.startsWith("#") || t.startsWith("//");
    }

    /** Handles a comment line. Returns true if it was an http-deck/JetBrains directive. */
    private static boolean directive(RequestSpec r, String t, int ln) {
        String c = t.startsWith("//") ? t.substring(2).trim() : t.substring(1).trim();
        Matcher m = DIRECTIVE.matcher(c);
        if (!m.matches()) {
            return false;
        }
        String name = m.group(1);
        String rest = m.group(2) == null ? "" : m.group(2).trim();
        switch (name) {
            case "name" -> {
                if (rest.isEmpty()) {
                    r.errors.add(new Problem(r.file, ln, "@name 뒤에 이름이 필요합니다"));
                } else {
                    r.name = rest;
                }
            }
            case "tag" -> {
                if (rest.isEmpty()) {
                    r.errors.add(new Problem(r.file, ln, "@tag 뒤에 태그가 필요합니다"));
                }
                for (String tag : rest.split("\\s+")) {
                    if (!tag.isEmpty() && !r.tags.contains(tag)) {
                        r.tags.add(tag);
                    }
                }
            }
            case "expect" -> {
                try {
                    r.expects.add(Expectation.parse(rest));
                    r.expectSources.add(rest);
                } catch (IllegalArgumentException e) {
                    r.errors.add(new Problem(r.file, ln, "잘못된 @expect: " + e.getMessage()));
                }
            }
            case "capture" -> {
                Matcher cm = CAPTURE.matcher(rest);
                if (!cm.matches()) {
                    r.errors.add(new Problem(r.file, ln, "@capture 형식은 '변수 = $.경로'입니다: " + rest));
                } else {
                    try {
                        JsonPath.parse(cm.group(2));
                        r.captures.add(new RequestSpec.Capture(cm.group(1), cm.group(2).trim()));
                    } catch (IllegalArgumentException e) {
                        r.errors.add(new Problem(r.file, ln, "잘못된 @capture: " + e.getMessage()));
                    }
                }
            }
            case "no-redirect" -> r.noRedirect = true;
            default -> {
                // Other JetBrains directives (@no-log, @no-cookie-jar, ...) are ignored.
                return false;
            }
        }
        return true;
    }

    private static void requestLine(RequestSpec r, String t, int ln) {
        r.line = ln;
        Matcher m = REQUEST_LINE.matcher(t);
        if (m.matches()) {
            String method = m.group(1).toUpperCase();
            if (METHODS.contains(method)) {
                r.method = method;
                r.url = m.group(2);
                return;
            }
            if (UNSUPPORTED_METHODS.contains(method)) {
                r.method = method;
                r.url = m.group(2);
                r.unsupported = "미지원 문법: " + method + " 요청은 실행하지 않습니다";
                return;
            }
        }
        if (!t.contains(" ") && looksLikeUrl(t)) {
            r.method = "GET";
            r.url = t;
            return;
        }
        Matcher m2 = Pattern.compile("^(\\S+)\\s+(HTTP/\\S+)$").matcher(t);
        if (m2.matches() && looksLikeUrl(m2.group(1))) {
            r.method = "GET";
            r.url = m2.group(1);
            return;
        }
        r.method = "";
        r.url = t;
        r.errors.add(new Problem(r.file, ln, "요청 줄을 해석할 수 없습니다: " + t));
    }

    private static boolean looksLikeUrl(String s) {
        return s.contains("://") || s.startsWith("{{") || s.startsWith("/") || HOST_URL.matcher(s).matches();
    }

    private static String cleanBody(RequestSpec r, List<String> bodyLines, int firstLine) {
        List<String> out = new ArrayList<>();
        boolean inHandler = false;
        for (int i = 0; i < bodyLines.size(); i++) {
            String line = bodyLines.get(i);
            String t = line.trim();
            if (inHandler) {
                if (t.contains("%}")) {
                    inHandler = false;
                }
                continue;
            }
            if (t.startsWith("> {%")) {
                addWarning(r, "미지원 스크립트: 응답 핸들러 '> {% ... %}'는 실행하지 않습니다 (" + r.file + ":" + (firstLine + i) + ")");
                inHandler = !t.substring(4).contains("%}");
                continue;
            }
            if (t.startsWith(">>")) {
                addWarning(r, "응답 저장 '" + t + "'은(는) 무시합니다 (" + r.file + ":" + (firstLine + i) + ")");
                continue;
            }
            if (t.startsWith("> ")) {
                addWarning(r, "미지원 스크립트: 응답 핸들러 '" + t + "'는 실행하지 않습니다 (" + r.file + ":" + (firstLine + i) + ")");
                continue;
            }
            if (t.startsWith("<> ")) {
                continue;
            }
            out.add(line);
        }
        while (!out.isEmpty() && out.getLast().isBlank()) {
            out.removeLast();
        }
        return String.join("\n", out);
    }

    private static void addWarning(RequestSpec r, String w) {
        if (!r.warnings.contains(w)) {
            r.warnings.add(w);
        }
    }

    private static String joinLines(String[] lines, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) {
                sb.append('\n');
            }
            sb.append(lines[i]);
        }
        return sb.toString();
    }
}
