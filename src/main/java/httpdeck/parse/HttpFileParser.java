package httpdeck.parse;

import httpdeck.assertion.Expectation;
import httpdeck.json.JsonException;
import httpdeck.json.JsonPath;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses the JetBrains HTTP Client subset described in DESIGN section 5. */
public final class HttpFileParser {
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD", "OPTIONS", "TRACE", "CONNECT");
    private static final Set<String> UNSUPPORTED = Set.of("WEBSOCKET", "GRPC", "GRAPHQL");
    private static final Set<String> DIRECTIVES = Set.of("@name", "@tag", "@expect", "@capture", "@no-redirect");
    private static final Pattern FILE_VAR = Pattern.compile("^@([A-Za-z_][\\w.\\-]*)\\s*=\\s*(.*)$");
    private static final Pattern CAPTURE = Pattern.compile("^([A-Za-z_][\\w.\\-]*)\\s*=\\s*(\\S.*)$");

    private HttpFileParser() {
    }

    private record Line(int number, String text) {
    }

    public static HttpFile parse(String relPath, String content) {
        if (content.startsWith("﻿")) {
            content = content.substring(1);
        }
        String[] all = content.split("\r?\n", -1);
        List<List<Line>> blocks = new ArrayList<>();
        List<Line> current = new ArrayList<>();
        for (int i = 0; i < all.length; i++) {
            if (all[i].startsWith("###") && (i > 0 || !current.isEmpty())) {
                blocks.add(current);
                current = new ArrayList<>();
            }
            current.add(new Line(i + 1, all[i]));
        }
        blocks.add(current);

        String fileName = relPath.substring(relPath.lastIndexOf('/') + 1);
        Map<String, String> vars = new LinkedHashMap<>();
        List<RequestSpec> requests = new ArrayList<>();
        List<ParseError> errors = new ArrayList<>();
        for (List<Line> block : blocks) {
            new BlockParser(relPath, fileName, block, vars, requests, errors).parse();
        }
        return new HttpFile(relPath, vars, requests, errors);
    }

    private static final class BlockParser {
        private final String file;
        private final String fileName;
        private final List<Line> lines;
        private final Map<String, String> vars;
        private final List<RequestSpec> requests;
        private final List<ParseError> errors;

        private String title;
        private String name;
        private final List<String> tags = new ArrayList<>();
        private final List<Expectation> expects = new ArrayList<>();
        private final List<Capture> captures = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private boolean noRedirect;
        private ParseError error;
        private int firstDirectiveLine;

        BlockParser(String file, String fileName, List<Line> lines, Map<String, String> vars,
                    List<RequestSpec> requests, List<ParseError> errors) {
            this.file = file;
            this.fileName = fileName;
            this.lines = lines;
            this.vars = vars;
            this.requests = requests;
            this.errors = errors;
        }

        void parse() {
            int i = 0;
            if (!lines.isEmpty() && lines.get(0).text().startsWith("###")) {
                title = lines.get(0).text().substring(3).trim();
                i = 1;
            }
            // Before the request line: comments, directives, file variables.
            Line requestLine = null;
            for (; i < lines.size(); i++) {
                Line l = lines.get(i);
                String t = l.text().trim();
                if (t.isEmpty()) {
                    continue;
                }
                if (isComment(t)) {
                    directive(l, t);
                    continue;
                }
                Matcher m = FILE_VAR.matcher(t);
                if (m.matches()) {
                    vars.put(m.group(1), m.group(2).trim());
                    continue;
                }
                requestLine = l;
                i++;
                break;
            }
            if (requestLine == null) {
                if (firstDirectiveLine > 0) {
                    error(firstDirectiveLine, "요청 줄이 없습니다. 주석 뒤에 'METHOD URL' 줄이 필요합니다.");
                }
                return;
            }

            String[] tokens = requestLine.text().trim().split("\\s+");
            String method;
            String url;
            String version = null;
            if (METHODS.contains(tokens[0]) || UNSUPPORTED.contains(tokens[0])) {
                method = tokens[0];
                url = tokens.length > 1 ? tokens[1] : "";
                if (UNSUPPORTED.contains(method)) {
                    // Unsupported, not malformed: the request is skipped but not listed as a parse error.
                    error = new ParseError(file, requestLine.number(), "미지원 문법: " + method + " 요청은 실행하지 않습니다.");
                } else if (tokens.length < 2) {
                    error(requestLine.number(), "URL이 없습니다.");
                } else if (tokens.length > 3 || (tokens.length == 3 && !tokens[2].startsWith("HTTP/"))) {
                    error(requestLine.number(), "요청 줄 형식이 잘못되었습니다(METHOD URL [HTTP/버전]): " + requestLine.text().trim());
                } else if (tokens.length == 3) {
                    version = tokens[2];
                }
            } else if (tokens.length == 1 || (tokens.length == 2 && tokens[1].startsWith("HTTP/"))) {
                method = "GET";
                url = tokens[0];
                version = tokens.length == 2 ? tokens[1] : null;
            } else {
                method = tokens[0];
                url = tokens[1];
                error(requestLine.number(), tokens[0].matches("[A-Z]+")
                        ? "알 수 없는 메서드입니다: " + tokens[0]
                        : "요청 줄 형식이 잘못되었습니다(METHOD URL [HTTP/버전]): " + requestLine.text().trim());
            }

            // URL continuation lines, then headers until a blank line.
            StringBuilder urlBuilder = new StringBuilder(url);
            List<Header> headers = new ArrayList<>();
            for (; i < lines.size(); i++) {
                Line l = lines.get(i);
                String t = l.text().trim();
                if (t.isEmpty()) {
                    i++;
                    break;
                }
                if (headers.isEmpty() && Character.isWhitespace(l.text().charAt(0)) && (t.startsWith("?") || t.startsWith("&"))) {
                    urlBuilder.append(t);
                    continue;
                }
                if (isComment(t)) {
                    directive(l, t);
                    continue;
                }
                int colon = t.indexOf(':');
                if (colon <= 0) {
                    error(l.number(), "헤더 형식이 잘못되었습니다('이름: 값'이어야 합니다): " + t);
                    continue;
                }
                headers.add(new Header(t.substring(0, colon).trim(), t.substring(colon + 1).trim()));
            }

            // Body until the end of the block; response handlers and >> are dropped with a warning.
            List<String> bodyLines = new ArrayList<>();
            boolean inHandler = false;
            for (; i < lines.size(); i++) {
                String text = lines.get(i).text();
                if (inHandler) {
                    if (text.contains("%}")) {
                        inHandler = false;
                    }
                    continue;
                }
                if (text.startsWith(">>")) {
                    warnings.add("응답 저장(" + text.trim() + ")은 지원하지 않아 무시합니다.");
                } else if (text.startsWith(">")) {
                    String h = text.substring(1).trim();
                    warnings.add("미지원 스크립트: 응답 핸들러(> " + (h.startsWith("{%") ? "{% ... %}" : h) + ")는 실행하지 않습니다.");
                    if (h.startsWith("{%") && !h.contains("%}")) {
                        inHandler = true;
                    }
                } else {
                    bodyLines.add(text);
                }
            }
            while (!bodyLines.isEmpty() && bodyLines.get(bodyLines.size() - 1).trim().isEmpty()) {
                bodyLines.remove(bodyLines.size() - 1);
            }
            String body = null;
            String bodyFile = null;
            if (bodyLines.size() == 1 && bodyLines.get(0).startsWith("< ")) {
                bodyFile = bodyLines.get(0).substring(2).trim();
            } else if (!bodyLines.isEmpty()) {
                body = String.join("\n", bodyLines);
            }

            int index = requests.size() + 1;
            String finalName = name != null ? name : (title != null && !title.isEmpty() ? title : fileName + "#" + index);
            requests.add(new RequestSpec(file + "#" + index, file, index, finalName, requestLine.number(),
                    method, urlBuilder.toString(), version, List.copyOf(headers), body, bodyFile,
                    List.copyOf(tags), List.copyOf(expects), List.copyOf(captures), noRedirect,
                    List.copyOf(warnings), error, raw()));
        }

        private String raw() {
            int end = lines.size();
            while (end > 0 && lines.get(end - 1).text().trim().isEmpty()) {
                end--;
            }
            StringBuilder sb = new StringBuilder();
            for (int j = 0; j < end; j++) {
                if (j > 0) {
                    sb.append('\n');
                }
                sb.append(lines.get(j).text());
            }
            return sb.toString();
        }

        private static boolean isComment(String t) {
            return t.startsWith("#") || t.startsWith("//");
        }

        private void directive(Line l, String t) {
            String c = (t.startsWith("//") ? t.substring(2) : t.replaceFirst("^#+", "")).trim();
            if (!c.startsWith("@")) {
                return;
            }
            String[] parts = c.split("\\s+", 2);
            String key = parts[0];
            String arg = parts.length > 1 ? parts[1].trim() : "";
            if (firstDirectiveLine == 0 && DIRECTIVES.contains(key)) {
                firstDirectiveLine = l.number();
            }
            switch (key) {
                case "@name" -> {
                    if (!arg.isEmpty()) {
                        name = arg;
                    }
                }
                case "@tag" -> {
                    for (String tag : arg.split("\\s+")) {
                        if (!tag.isEmpty() && !tags.contains(tag)) {
                            tags.add(tag);
                        }
                    }
                }
                case "@expect" -> {
                    try {
                        expects.add(Expectation.parse(arg));
                    } catch (IllegalArgumentException e) {
                        error(l.number(), "@expect 오류: " + e.getMessage());
                    }
                }
                case "@capture" -> {
                    Matcher m = CAPTURE.matcher(arg);
                    if (!m.matches()) {
                        error(l.number(), "@capture 형식은 '# @capture 변수 = $.경로'입니다: " + arg);
                        return;
                    }
                    try {
                        captures.add(new Capture(m.group(1), JsonPath.parse(m.group(2).trim())));
                    } catch (JsonException e) {
                        error(l.number(), "@capture 오류: " + e.getMessage());
                    }
                }
                case "@no-redirect" -> noRedirect = true;
                default -> warnings.add("알 수 없는 주석 " + key + "은 무시합니다.");
            }
        }

        private void error(int line, String message) {
            ParseError e = new ParseError(file, line, message);
            errors.add(e);
            if (error == null) {
                error = e;
            }
        }
    }
}
