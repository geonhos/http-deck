package httpdeck.parse;

import httpdeck.assertion.Expectation;
import httpdeck.json.JsonPath;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** JetBrains HTTP Client 문법의 부분 집합을 읽습니다. */
public final class HttpParser {
    private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS", "TRACE");
    private static final Set<String> UNSUPPORTED = Set.of("WEBSOCKET", "GRPC", "GRAPHQL", "CONNECT");
    private static final Pattern FILE_VAR = Pattern.compile("^@([A-Za-z_][\\w.-]*)\\s*=\\s*(.*)$");
    private static final Pattern CAPTURE = Pattern.compile("^([A-Za-z_][\\w.-]*)\\s*=\\s*(\\S.*)$");
    private static final Pattern HEADER = Pattern.compile("^([!#$%&'*+.^_`|~0-9A-Za-z-]+)\\s*:\\s?(.*)$");

    private HttpParser() {}

    public static ParsedFile parse(String relPath, String text, Path baseDir) {
        String[] lines = text.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        String fileName = relPath.contains("/") ? relPath.substring(relPath.lastIndexOf('/') + 1) : relPath;
        Map<String, String> fileVars = new LinkedHashMap<>();
        List<RequestDef> out = new ArrayList<>();

        // 블록 나누기: ### 줄마다 새 블록
        List<int[]> blocks = new ArrayList<>(); // [시작 줄 index(### 줄 또는 0), 내용 시작 index, 끝 index(제외)]
        int start = 0;
        boolean firstHasHeader = false;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].startsWith("###")) {
                if (i > 0 || firstHasHeader) blocks.add(new int[] {start, i});
                start = i;
                if (i == 0) firstHasHeader = true;
            }
        }
        blocks.add(new int[] {start, lines.length});

        // 파일 변수는 파일 전체에 적용되므로 먼저 모읍니다.
        for (int[] b : blocks) collectVars(lines, b[0], b[1], fileVars);

        int index = 0;
        for (int[] b : blocks) {
            RequestDef r = parseBlock(lines, b[0], b[1], relPath, fileName, baseDir);
            if (r == null) continue;
            index++;
            r.index = index;
            r.file = relPath;
            r.id = relPath + "#" + index;
            if (r.name == null || r.name.isBlank()) r.name = fileName + "#" + index;
            out.add(r);
        }
        return new ParsedFile(relPath, out, fileVars);
    }

    private static void collectVars(String[] lines, int from, int to, Map<String, String> vars) {
        boolean inRequest = false;
        for (int i = from; i < to; i++) {
            String t = lines[i].trim();
            if (lines[i].startsWith("###")) continue;
            if (!inRequest) {
                Matcher m = FILE_VAR.matcher(t);
                if (m.matches()) { vars.put(m.group(1), m.group(2).trim()); continue; }
                if (t.isEmpty() || isComment(t)) continue;
                inRequest = true;
            }
        }
    }

    /** http-deck 주석(@name, @tag, @expect, @capture, @no-redirect)이면 r 에 반영하고 true. @name 은 호출한 쪽이 처리합니다. */
    private static boolean annotation(RequestDef r, String c, int ln) {
        String word = c.split("\\s+", 2)[0];
        switch (word) {
            case "@name" -> { return true; }
            case "@tag" -> {
                for (String tag : c.substring(4).trim().split("[\\s,]+")) {
                    if (!tag.isEmpty() && !r.tags.contains(tag)) r.tags.add(tag);
                }
                return true;
            }
            case "@expect" -> {
                String e = c.substring(7).trim();
                try {
                    Expectation.parse(e);
                    r.expects.add(e);
                    r.expectLines.add(ln);
                } catch (IllegalArgumentException ex) {
                    r.fail(ln, "@expect 오류: " + ex.getMessage());
                }
                return true;
            }
            case "@capture" -> {
                Matcher m = CAPTURE.matcher(c.substring(8).trim());
                if (!m.matches()) {
                    r.fail(ln, "@capture 형식은 '변수 = $.경로' 입니다: " + c);
                } else {
                    try {
                        JsonPath.validate(m.group(2).trim());
                        r.captures.add(new RequestDef.Capture(m.group(1), m.group(2).trim()));
                    } catch (IllegalArgumentException ex) {
                        r.fail(ln, "@capture 오류: " + ex.getMessage());
                    }
                }
                return true;
            }
            case "@no-redirect" -> {
                r.noRedirect = true;
                return true;
            }
            default -> { return false; }
        }
    }

    private static boolean isComment(String t) { return t.startsWith("#") || t.startsWith("//"); }

    private static String commentText(String t) {
        return (t.startsWith("//") ? t.substring(2) : t.substring(1)).trim();
    }

    private static RequestDef parseBlock(String[] lines, int from, int to, String relPath, String fileName, Path baseDir) {
        RequestDef r = new RequestDef();
        int i = from;
        if (i < to && lines[i].startsWith("###")) {
            String title = lines[i].substring(3).trim();
            if (!title.isEmpty()) r.name = title;
            i++;
        }
        String explicitName = null;
        boolean annotated = false;
        int blockLine = from + 1;
        // 1) 요청 줄 앞: 주석, 주석 태그, 파일 변수
        for (; i < to; i++) {
            String t = lines[i].trim();
            if (t.isEmpty()) continue;
            if (FILE_VAR.matcher(t).matches()) continue;
            if (isComment(t)) {
                String c = commentText(t);
                if (c.startsWith("@name ") || c.equals("@name")) explicitName = c.substring(5).trim();
                if (annotation(r, c, i + 1)) annotated = true;
                continue;
            }
            break;
        }
        if (explicitName != null && !explicitName.isEmpty()) r.name = explicitName;
        if (i >= to) {
            if (!annotated) return null; // 요청이 없는 블록(파일 변수만 있는 머리말 등)
            r.line = blockLine;
            r.raw = join(lines, from, to);
            r.fail(blockLine, "요청 줄이 없습니다 (예: GET https://example.com)");
            return r;
        }

        // 2) 요청 줄
        int reqLine = i;
        r.line = reqLine + 1;
        String[] parts = lines[i].trim().split("\\s+");
        String first = parts[0];
        String url;
        if (METHODS.contains(first)) {
            r.method = first;
            url = parts.length > 1 ? parts[1] : "";
        } else if (UNSUPPORTED.contains(first.toUpperCase())) {
            r.method = first.toUpperCase();
            url = parts.length > 1 ? parts[1] : "";
            r.unsupported = true;
            r.warnings.add("미지원 문법: " + r.method + " 요청은 실행하지 않습니다");
        } else if (looksLikeUrl(first)) {
            url = first;
        } else {
            r.fail(r.line, "알 수 없는 요청 줄입니다: " + lines[i].trim());
            url = "";
        }
        if (parts.length > 2 && !parts[2].startsWith("HTTP/")) {
            r.fail(r.line, "요청 줄 형식은 'METHOD URL [HTTP/버전]' 입니다: " + lines[i].trim());
        }
        if (url.isEmpty() && r.error == null) r.fail(r.line, "URL이 없습니다");
        i++;
        StringBuilder u = new StringBuilder(url);
        while (i < to && !lines[i].isEmpty() && Character.isWhitespace(lines[i].charAt(0))) {
            String t = lines[i].trim();
            if (t.startsWith("?") || t.startsWith("&")) {
                u.append(t);
                i++;
            } else {
                break;
            }
        }
        r.url = u.toString();

        // 3) 헤더: 빈 줄 전까지
        for (; i < to; i++) {
            String line = lines[i];
            String t = line.trim();
            if (t.isEmpty()) { i++; break; }
            if (t.startsWith(">")) break; // 응답 핸들러가 본문 없이 바로 옴
            if (isComment(t)) {
                // 요청 줄 뒤(헤더 사이)에 쓴 http-deck 주석도 반영합니다. 조용히 버리면 검증이 빠집니다.
                String c = commentText(t);
                if (c.startsWith("@name ")) {
                    String n = c.substring(5).trim();
                    if (!n.isEmpty()) r.name = n;
                }
                annotation(r, c, i + 1);
                continue;
            }
            Matcher m = HEADER.matcher(t);
            if (m.matches()) {
                r.headers.add(new String[] {m.group(1), m.group(2).trim()});
            } else {
                r.fail(i + 1, "잘못된 헤더 줄입니다 ('이름: 값' 형식이어야 합니다): " + t);
            }
        }

        // 4) 본문: 다음 ### 전까지. 응답 핸들러와 >> 는 빼고 경고.
        List<String> body = new ArrayList<>();
        for (; i < to; i++) {
            String line = lines[i];
            String t = line.trim();
            if (t.startsWith(">>")) {
                r.warnings.add("응답 저장(" + t + ")은 지원하지 않아 무시합니다 (" + relPath + ":" + (i + 1) + ")");
                continue;
            }
            if (t.startsWith("> {%") || t.startsWith(">{%")) {
                r.warnings.add("미지원 스크립트: 응답 핸들러 스크립트는 실행하지 않습니다 (" + relPath + ":" + (i + 1) + ")");
                // 스크립트가 여러 줄이면 %} 줄까지 건너뜁니다.
                boolean closedOnSameLine = t.endsWith("%}") && t.indexOf("%}") > t.indexOf("{%");
                if (!closedOnSameLine) {
                    while (i + 1 < to && !lines[i].trim().endsWith("%}")) i++;
                }
                continue;
            }
            if (isHandlerFile(t)) {
                r.warnings.add("미지원 스크립트: 응답 핸들러 " + t.substring(1).trim() + " 는 실행하지 않습니다 (" + relPath + ":" + (i + 1) + ")");
                continue;
            }
            body.add(line);
        }
        while (!body.isEmpty() && body.get(body.size() - 1).trim().isEmpty()) body.remove(body.size() - 1);
        while (!body.isEmpty() && body.get(0).trim().isEmpty()) body.remove(0);
        if (body.size() == 1 && body.get(0).trim().startsWith("< ")) {
            String p = body.get(0).trim().substring(2).trim();
            Path f = (baseDir == null ? Path.of(".") : baseDir).resolve(p).normalize();
            if (!Files.isRegularFile(f)) {
                r.fail(r.line, "본문 파일을 찾을 수 없습니다: " + p);
            }
            r.bodyFile = f;
            r.body = "< " + p;
        } else {
            r.body = String.join("\n", body);
        }
        r.raw = join(lines, from, to).replaceAll("\\s+$", "");
        return r;
    }

    /** `> ./script.js` 형태의 응답 핸들러 파일 줄. `> 인용문` 같은 일반 본문 줄은 아닙니다. */
    private static boolean isHandlerFile(String t) {
        if (!t.startsWith(">") || t.startsWith(">>")) return false;
        String rest = t.substring(1).trim();
        return !rest.isEmpty() && !rest.contains(" ") && rest.endsWith(".js");
    }

    private static boolean looksLikeUrl(String s) {
        return s.startsWith("http://") || s.startsWith("https://") || s.startsWith("{{") || s.startsWith("/");
    }

    private static String join(String[] lines, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (i > from) sb.append('\n');
            sb.append(lines[i]);
        }
        return sb.toString();
    }
}
