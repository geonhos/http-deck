package httpdeck.run;

import httpdeck.assertion.Asserter;
import httpdeck.env.EnvConfig;
import httpdeck.env.Masker;
import httpdeck.env.Resolver;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.json.JsonPath;
import httpdeck.parse.RequestSpec;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;

import java.io.IOException;
import java.net.ConnectException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sends requests one by one, in order, and records masked results. */
public final class Runner {
    public static final int MAX_BODY_BYTES = 256 * 1024;
    private static final Set<String> RESTRICTED = Set.of("host", "content-length", "connection", "expect", "upgrade");

    private final Workspace ws;
    private final Duration timeout;
    private final RunStore store;

    public Runner(Workspace ws, Duration timeout, RunStore store) {
        this.ws = ws;
        this.timeout = timeout;
        this.store = store;
    }

    /** Creates a run record with every result pending. */
    public static RunRecord prepare(String env, String scope, List<RequestSpec> specs, Masker masker) {
        RunRecord run = RunRecord.create(env, masker.mask(scope));
        int i = 0;
        for (RequestSpec s : specs) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("index", i++);
            r.put("id", s.id);
            r.put("name", masker.mask(s.name));
            r.put("file", s.file);
            r.put("line", s.line);
            r.put("status", "pending");
            r.put("method", s.method);
            r.put("url", masker.mask(s.url));
            r.put("note", "");
            run.results.add(r);
        }
        return run;
    }

    /** Runs every request of the record, in order. Saves after each request. */
    public void execute(RunRecord run, List<RequestSpec> specs, AtomicBoolean stop) {
        long started = System.nanoTime();
        Masker masker = ws.masker;
        Map<String, EnvConfig.Var> envVars = ws.env.vars(run.env);
        Map<String, String> captures = new LinkedHashMap<>();
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient follow = client(cookies, HttpClient.Redirect.NORMAL);
        HttpClient noFollow = client(cookies, HttpClient.Redirect.NEVER);
        try {
            for (int i = 0; i < specs.size(); i++) {
                RequestSpec spec = specs.get(i);
                Map<String, Object> res = run.result(i);
                if (stop.get()) {
                    skip(run, res, "중지되어 실행하지 않았습니다");
                    continue;
                }
                synchronized (run) {
                    run.current = i;
                    res.put("status", "running");
                }
                Map<String, Object> out;
                try {
                    out = runOne(spec, envVars, captures, masker, spec.noRedirect ? noFollow : follow, stop);
                } catch (RuntimeException | StackOverflowError e) {
                    // One bad request or response must not end the whole run.
                    out = new LinkedHashMap<>();
                    out.put("status", "error");
                    out.put("error", masker.mask("요청을 처리하지 못했습니다: " + e));
                }
                synchronized (run) {
                    res.putAll(out);
                    run.durationMs = (System.nanoTime() - started) / 1_000_000;
                }
                if (store != null) {
                    store.save(run);
                }
            }
        } finally {
            synchronized (run) {
                run.current = -1;
                run.durationMs = (System.nanoTime() - started) / 1_000_000;
                run.state = stop.get() ? RunRecord.STOPPED : RunRecord.DONE;
            }
            follow.close();
            noFollow.close();
            if (store != null) {
                store.save(run);
            }
        }
    }

    private static void skip(RunRecord run, Map<String, Object> res, String why) {
        synchronized (run) {
            res.put("status", "skipped");
            res.put("error", why);
        }
    }

    private HttpClient client(CookieManager cookies, HttpClient.Redirect redirect) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .cookieHandler(cookies)
                .followRedirects(redirect)
                .connectTimeout(timeout)
                .build();
    }

    private Map<String, Object> runOne(RequestSpec spec, Map<String, EnvConfig.Var> envVars,
                                       Map<String, String> captures, Masker masker, HttpClient client,
                                       AtomicBoolean stop) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>(spec.warnings);
        out.put("warnings", maskAll(masker, warnings));
        if (!spec.errors.isEmpty()) {
            RequestSpec.Problem p = spec.errors.getFirst();
            out.put("status", "skipped");
            out.put("error", masker.mask("파싱 오류로 실행하지 않았습니다: " + p.where() + " " + p.message()));
            return out;
        }
        if (spec.unsupported != null) {
            out.put("status", "skipped");
            out.put("error", spec.unsupported);
            return out;
        }

        Resolver resolver = new Resolver(captures, spec.fileVars, envVars);
        Set<String> missing = new LinkedHashSet<>();
        Resolver.Result url = resolver.resolve(spec.url);
        missing.addAll(url.missing());
        List<String[]> headers = new ArrayList<>();
        List<Object> maskedHeaders = new ArrayList<>();
        for (RequestSpec.Header h : spec.headers) {
            Resolver.Result n = resolver.resolve(h.name());
            Resolver.Result v = resolver.resolve(h.value());
            missing.addAll(n.missing());
            missing.addAll(v.missing());
            headers.add(new String[]{n.actual(), v.actual()});
            maskedHeaders.add(List.of(masker.mask(n.masked()), masker.mask(v.masked())));
        }
        String bodyText;
        String maskedBody;
        try {
            String withFiles = inlineFiles(spec);
            Resolver.Result body = resolver.resolve(withFiles);
            missing.addAll(body.missing());
            bodyText = body.actual();
            maskedBody = masker.mask(body.masked());
        } catch (IOException e) {
            out.put("status", "error");
            out.put("error", masker.mask("본문 파일을 읽을 수 없습니다: " + e.getMessage()));
            out.put("url", masker.mask(url.masked()));
            return out;
        }
        out.put("method", spec.method);
        out.put("url", masker.mask(url.masked()));
        out.put("headers", maskedHeaders);
        out.put("body", maskedBody);

        if (!missing.isEmpty()) {
            Set<String> captured = ws.capturedVarNames();
            List<String> fromCapture = new ArrayList<>();
            for (String m : missing) {
                if (captured.contains(m)) {
                    fromCapture.add(m);
                }
            }
            String msg = "정의되지 않은 변수: " + String.join(", ", missing);
            if (!fromCapture.isEmpty()) {
                msg += " (앞 요청의 @capture가 값을 만들지 못했습니다: " + String.join(", ", fromCapture) + ")";
            }
            out.put("status", "error");
            out.put("error", masker.mask(msg));
            out.put("missing", new ArrayList<>(missing));
            return out;
        }

        HttpRequest request;
        try {
            HttpRequest.Builder b = HttpRequest.newBuilder(toUri(url.actual())).timeout(timeout);
            for (String[] h : headers) {
                if (RESTRICTED.contains(h[0].toLowerCase(Locale.ROOT))) {
                    warnings.add("JDK HTTP 클라이언트가 직접 정하는 헤더라 보내지 않았습니다: " + h[0]);
                    continue;
                }
                try {
                    b.header(h[0], h[1]);
                } catch (IllegalArgumentException e) {
                    warnings.add("헤더를 보낼 수 없습니다: " + h[0] + " (" + e.getMessage() + ")");
                }
            }
            HttpRequest.BodyPublisher pub = bodyText.isEmpty()
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(bodyText, StandardCharsets.UTF_8);
            b.method(spec.method, pub);
            request = b.build();
        } catch (IllegalArgumentException e) {
            out.put("status", "error");
            out.put("error", masker.mask("잘못된 요청입니다: " + e.getMessage()));
            out.put("warnings", maskAll(masker, warnings));
            return out;
        }

        long t0 = System.nanoTime();
        HttpResponse<byte[]> resp;
        try {
            CompletableFuture<HttpResponse<byte[]>> f = client.sendAsync(request, HttpResponse.BodyHandlers.ofByteArray());
            while (true) {
                try {
                    resp = f.get(100, TimeUnit.MILLISECONDS);
                    break;
                } catch (TimeoutException te) {
                    if (stop.get()) {
                        f.cancel(true);
                        out.put("status", "skipped");
                        out.put("error", "중지되어 응답을 기다리지 않았습니다");
                        out.put("warnings", maskAll(masker, warnings));
                        return out;
                    }
                }
            }
        } catch (ExecutionException e) {
            Throwable c = e.getCause() == null ? e : e.getCause();
            out.put("status", "error");
            out.put("timeMs", (System.nanoTime() - t0) / 1_000_000);
            out.put("error", masker.mask(describe(c)));
            out.put("warnings", maskAll(masker, warnings));
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            out.put("status", "skipped");
            out.put("error", "중지되었습니다");
            return out;
        }
        long timeMs = (System.nanoTime() - t0) / 1_000_000;

        byte[] bytes = resp.body() == null ? new byte[0] : resp.body();
        Charset cs = charset(resp.headers().firstValue("content-type").orElse(""));
        String fullBody = new String(bytes, cs);
        List<String[]> respHeaders = new ArrayList<>();
        List<Object> maskedRespHeaders = new ArrayList<>();
        resp.headers().map().forEach((k, vs) -> {
            if (k.equals(":status")) {
                return;
            }
            for (String v : vs) {
                respHeaders.add(new String[]{k, v});
                maskedRespHeaders.add(List.of(k, masker.mask(v)));
            }
        });

        Asserter.Response ar = new Asserter.Response(resp.statusCode(), respHeaders, fullBody, timeMs);
        List<Asserter.Result> results = Asserter.evaluateAll(spec.expects, ar, masker::mask);
        List<Object> asserts = new ArrayList<>();
        boolean allPass = true;
        for (Asserter.Result r : results) {
            allPass &= r.passed();
            Map<String, Object> m = r.toJson();
            m.put("expression", masker.mask(r.expression()));
            m.put("expected", masker.mask(r.expected()));
            m.put("actual", masker.mask(r.actual()));
            asserts.add(m);
        }

        Map<String, Object> captured = new LinkedHashMap<>();
        if (!spec.captures.isEmpty()) {
            Object json = null;
            boolean isJson;
            try {
                json = Json.parse(fullBody);
                isJson = true;
            } catch (Json.JsonException e) {
                isJson = false;
            }
            for (RequestSpec.Capture c : spec.captures) {
                if (!isJson) {
                    warnings.add("@capture " + c.var() + ": 응답이 JSON이 아니라 값을 저장하지 못했습니다");
                    continue;
                }
                JsonPath.Found f = JsonPath.parse(c.path()).eval(json);
                if (!f.found() || f.value() == null) {
                    warnings.add("@capture " + c.var() + ": " + c.path() + " 값이 응답에 없습니다");
                    continue;
                }
                String v = f.value() instanceof String s ? s : Json.stringify(f.value());
                captures.put(c.var(), v);
                captured.put(c.var(), masker.mask(v));
            }
        }

        // Mask before cutting so a secret that crosses the cut cannot leave a readable prefix.
        String storedBody = maskJsonEscapes(masker.mask(fullBody), masker, warnings);
        byte[] maskedBytes = storedBody.getBytes(cs);
        boolean truncated = maskedBytes.length > MAX_BODY_BYTES;
        if (truncated) {
            storedBody = new String(maskedBytes, 0, MAX_BODY_BYTES, cs);
        }

        out.put("status", allPass ? "pass" : "fail");
        out.put("responseCode", resp.statusCode());
        out.put("responseHeaders", maskedRespHeaders);
        out.put("responseBody", storedBody);
        out.put("truncated", truncated);
        out.put("responseSize", bytes.length);
        out.put("timeMs", timeMs);
        out.put("assertions", asserts);
        out.put("implicit", spec.expects.isEmpty());
        out.put("captures", captured);
        out.put("warnings", maskAll(masker, warnings));
        return out;
    }

    /**
     * A JSON body can hide a secret behind escapes such as {@code \\u0068}: the raw text does not match, but the UI
     * and the report decode the JSON when they pretty-print it. If the decoded JSON still holds a secret, store
     * the re-serialized, masked JSON instead of the raw text.
     */
    static String maskJsonEscapes(String masked, Masker masker, List<String> warnings) {
        String t = masked.trim();
        if (!(t.startsWith("{") || t.startsWith("["))) {
            return masked;
        }
        try {
            String decoded = Json.stringify(Json.parse(t));
            String again = masker.mask(decoded);
            if (!again.equals(decoded)) {
                warnings.add("응답 JSON의 이스케이프 안에 비밀값이 있어 본문을 다시 써서 가렸습니다");
                return again;
            }
        } catch (Json.JsonException e) {
            // not JSON: the raw masking is all there is to do
        }
        return masked;
    }

    private static List<String> maskAll(Masker masker, List<String> l) {
        List<String> out = new ArrayList<>();
        for (String s : l) {
            out.add(masker.mask(s));
        }
        return out;
    }

    private static URI toUri(String url) {
        String u = url.trim().replace(" ", "%20");
        if (!u.contains("://")) {
            u = "http://" + u;
        }
        URI uri = URI.create(u);
        if (uri.getHost() == null) {
            throw new IllegalArgumentException("호스트가 없는 URL입니다: " + url);
        }
        return uri;
    }

    private String describe(Throwable c) {
        if (c instanceof HttpConnectTimeoutException) {
            return "연결 시간 초과 (" + timeout.toSeconds() + "초)";
        }
        if (c instanceof HttpTimeoutException) {
            return "시간 초과 (" + timeout.toSeconds() + "초)";
        }
        if (c instanceof ConnectException) {
            return "연결 실패: 서버에 연결할 수 없습니다" + (c.getMessage() == null ? "" : " (" + c.getMessage() + ")");
        }
        String msg = c.getMessage();
        return "요청 실패: " + c.getClass().getSimpleName() + (msg == null ? "" : " " + msg);
    }

    private static final Pattern CHARSET = Pattern.compile("(?i)charset=\"?([^;\"\\s]+)");

    private static Charset charset(String contentType) {
        Matcher m = CHARSET.matcher(contentType);
        if (m.find()) {
            try {
                return Charset.forName(m.group(1));
            } catch (RuntimeException ignored) {
                // fall through
            }
        }
        return StandardCharsets.UTF_8;
    }

    /**
     * A body line {@code < path} (with a space) or {@code <./path}. A line such as {@code </user>} is XML,
     * not a file reference.
     */
    static boolean isFileRef(String t) {
        return (t.startsWith("< ") && t.length() > 2) || t.startsWith("<./") || t.startsWith("<../");
    }

    /** Replaces body lines {@code < ./path} with the file content, relative to the .http file. */
    public static String inlineFiles(RequestSpec spec) throws IOException {
        if (spec.body == null || spec.body.isEmpty()) {
            return "";
        }
        String[] lines = spec.body.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            String t = line.trim();
            if (isFileRef(t)) {
                String p = t.substring(1).trim();
                Path path = spec.baseDir == null ? Path.of(p) : spec.baseDir.resolve(p).normalize();
                sb.append(Files.readString(path, StandardCharsets.UTF_8));
            } else {
                sb.append(line);
            }
            if (i < lines.length - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }
}
