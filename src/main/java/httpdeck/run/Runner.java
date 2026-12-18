package httpdeck.run;

import httpdeck.assertion.AssertionResult;
import httpdeck.assertion.Expectation;
import httpdeck.assertion.ResponseData;
import httpdeck.env.Environments;
import httpdeck.env.Masker;
import httpdeck.env.Resolver;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.json.JsonPath;
import httpdeck.parse.RequestDef;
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
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 요청을 트리 순서대로 하나씩 보냅니다. 실행마다 쿠키 저장소와 @capture 변수를 새로 만듭니다. */
public final class Runner {
    public static final int MAX_BODY = 256 * 1024;

    private final Workspace ws;
    private final Environments envs;
    private final Duration timeout;
    private final Masker masker;

    public Runner(Workspace ws, Environments envs, Duration timeout) {
        this.ws = ws;
        this.envs = envs;
        this.timeout = timeout;
        this.masker = envs.masker();
    }

    /** 요청 id 를 트리 순서로 정렬하고 없는 id 는 뺍니다. */
    public List<String> orderIds(java.util.Collection<String> ids) {
        Set<String> want = new LinkedHashSet<>(ids);
        List<String> out = new ArrayList<>();
        for (RequestDef r : ws.requests()) if (want.contains(r.id)) out.add(r.id);
        return out;
    }

    /** 태그 중 하나라도 있으면 포함(OR). 태그가 없으면 전체. */
    public List<String> idsForTags(List<String> tags) {
        List<String> out = new ArrayList<>();
        for (RequestDef r : ws.requests()) {
            if (tags.isEmpty() || r.tags.stream().anyMatch(tags::contains)) out.add(r.id);
        }
        return out;
    }

    /** 실행을 끝까지 진행합니다. 요청 하나가 끝날 때마다 onProgress 를 부릅니다. */
    public void execute(RunState run, Consumer<RunState> onProgress) {
        long t0 = System.nanoTime();
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient follow = client(cookies, HttpClient.Redirect.NORMAL);
        HttpClient noFollow = client(cookies, HttpClient.Redirect.NEVER);
        Map<String, String> captures = new HashMap<>();
        try {
            for (int i = 0; i < run.ids.size(); i++) {
                String id = run.ids.get(i);
                RequestDef def = ws.request(id);
                run.current = def == null ? id : def.name;
                Map<String, Object> result;
                if (run.stopRequested) {
                    result = skipped(i, id, def, "실행을 중지해서 건너뛰었습니다");
                } else if (def == null) {
                    result = skipped(i, id, null, "요청을 찾을 수 없습니다 (파일이 바뀌었을 수 있습니다)");
                } else if (def.error != null) {
                    result = skipped(i, id, def, "파싱 오류 " + def.file + ":" + def.errorLine + " — " + def.error);
                } else if (def.unsupported) {
                    result = skipped(i, id, def, "미지원 문법이라 실행하지 않았습니다");
                } else {
                    try {
                        result = send(i, def, run, captures, def.noRedirect ? noFollow : follow);
                    } catch (RuntimeException | StackOverflowError e) {
                        // 요청 하나의 예기치 못한 오류가 실행 전체를 멈추지 않게 합니다.
                        result = base(i, id, def);
                        result.put("status", "error");
                        result.put("error", "처리 중 오류: " + e);
                    }
                }
                run.add(castMap(masker.maskDeep(result)));
                run.durationMs = (System.nanoTime() - t0) / 1_000_000;
                if (onProgress != null) onProgress.accept(run);
            }
        } finally {
            run.current = null;
            run.durationMs = (System.nanoTime() - t0) / 1_000_000;
            run.status = run.stopRequested ? "stopped" : "done";
            if (onProgress != null) onProgress.accept(run);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) { return (Map<String, Object>) o; }

    private HttpClient client(CookieManager cookies, HttpClient.Redirect redirect) {
        return HttpClient.newBuilder()
                .cookieHandler(cookies)
                .followRedirects(redirect)
                .connectTimeout(timeout)
                .version(HttpClient.Version.HTTP_1_1)
                .build();
    }

    private Map<String, Object> base(int index, String id, RequestDef def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("index", index);
        m.put("requestId", id);
        m.put("name", def == null ? id : def.name);
        m.put("file", def == null ? null : def.file);
        m.put("line", def == null ? 0 : def.line);
        m.put("tags", def == null ? List.of() : def.tags);
        m.put("request", null);
        m.put("response", null);
        m.put("timeMs", 0L);
        m.put("assertions", List.of());
        m.put("status", "skipped");
        m.put("error", null);
        m.put("warnings", def == null ? new ArrayList<>() : new ArrayList<>(def.warnings));
        m.put("captured", List.of());
        m.put("note", "");
        return m;
    }

    private Map<String, Object> skipped(int index, String id, RequestDef def, String why) {
        Map<String, Object> m = base(index, id, def);
        m.put("error", why);
        if (def != null) m.put("request", requestRecord(def.method, def.url, headerRecords(def.headers), def.body));
        return m;
    }

    private static List<Object> headerRecords(List<String[]> hs) {
        List<Object> out = new ArrayList<>();
        for (String[] h : hs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", h[0]);
            m.put("value", h[1]);
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> requestRecord(String method, String url, List<Object> headers, String body) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("method", method);
        m.put("url", url);
        m.put("headers", headers);
        m.put("body", body);
        return m;
    }

    private Map<String, Object> send(int index, RequestDef def, RunState run, Map<String, String> captures, HttpClient client) {
        String env = run.env;
        Map<String, Object> m = base(index, def.id, def);
        @SuppressWarnings("unchecked")
        List<String> warnings = (List<String>) m.get("warnings");
        Resolver res = new Resolver(captures, ws.fileVars(def.file), envs, env);
        Set<String> missing = new LinkedHashSet<>();
        Resolver.Resolved url = res.resolve(def.url);
        missing.addAll(url.missing());
        List<String[]> realHeaders = new ArrayList<>();
        List<String[]> maskedHeaders = new ArrayList<>();
        for (String[] h : def.headers) {
            Resolver.Resolved n = res.resolve(h[0]), v = res.resolve(h[1]);
            missing.addAll(n.missing());
            missing.addAll(v.missing());
            realHeaders.add(new String[] {n.real(), v.real()});
            maskedHeaders.add(new String[] {n.masked(), v.masked()});
        }
        byte[] bodyBytes;
        String maskedBody;
        if (def.bodyFile != null) {
            try {
                bodyBytes = Files.readAllBytes(def.bodyFile);
                maskedBody = new String(bodyBytes, StandardCharsets.UTF_8);
            } catch (IOException e) {
                m.put("status", "error");
                m.put("error", "본문 파일을 읽을 수 없습니다: " + e.getMessage());
                return m;
            }
        } else {
            Resolver.Resolved b = res.resolve(def.body);
            missing.addAll(b.missing());
            bodyBytes = b.real().getBytes(StandardCharsets.UTF_8);
            maskedBody = b.masked();
        }
        m.put("request", requestRecord(def.method, url.masked(), headerRecords(maskedHeaders), maskedBody));
        if (!missing.isEmpty()) {
            m.put("status", "error");
            m.put("error", "정의되지 않은 변수: " + String.join(", ", missing) + " — 요청을 보내지 않았습니다");
            return m;
        }

        HttpRequest.Builder rb;
        try {
            URI uri = URI.create(url.real().trim());
            if (uri.getScheme() == null || !(uri.getScheme().equals("http") || uri.getScheme().equals("https")))
                throw new IllegalArgumentException("http 또는 https URL이 아닙니다");
            rb = HttpRequest.newBuilder(uri).timeout(timeout);
        } catch (IllegalArgumentException e) {
            m.put("status", "error");
            m.put("error", "잘못된 URL: " + url.masked() + " (" + e.getMessage() + ")");
            return m;
        }
        for (String[] h : realHeaders) {
            try {
                rb.header(h[0], h[1]);
            } catch (IllegalArgumentException e) {
                warnings.add("헤더 " + h[0] + " 는 HTTP 클라이언트가 직접 정하므로 보내지 않았습니다");
            }
        }
        rb.method(def.method, bodyBytes.length == 0 ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(bodyBytes));

        long start = System.nanoTime();
        HttpResponse<byte[]> resp;
        java.util.concurrent.CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(rb.build(), HttpResponse.BodyHandlers.ofByteArray());
        run.inFlight = future;
        try {
            if (run.stopRequested) future.cancel(true); // stop() 이 inFlight 를 넣기 직전에 불렸을 때
            try {
                resp = future.get();
            } catch (java.util.concurrent.CancellationException e) {
                return stoppedInFlight(m, start);
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable c = e.getCause();
                if (c instanceof java.util.concurrent.CancellationException) return stoppedInFlight(m, start);
                if (c instanceof IOException io) throw io;
                throw new IOException(c == null ? "알 수 없는 오류" : c.toString(), c);
            } finally {
                run.inFlight = null;
            }
        } catch (HttpConnectTimeoutException e) {
            return error(m, start, "연결 시간 초과 (" + timeout.toSeconds() + "초)");
        } catch (HttpTimeoutException e) {
            return error(m, start, "응답 시간 초과 (" + timeout.toSeconds() + "초)");
        } catch (ConnectException e) {
            return error(m, start, "연결 실패: " + url.masked() + " 에 연결할 수 없습니다");
        } catch (IOException e) {
            return error(m, start, "요청 실패: " + e.getClass().getSimpleName() + (e.getMessage() == null ? "" : " " + e.getMessage()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error(m, start, "중단되었습니다");
        }
        long timeMs = (System.nanoTime() - start) / 1_000_000;
        m.put("timeMs", timeMs);

        List<String[]> respHeaders = new ArrayList<>();
        resp.headers().map().forEach((k, vs) -> {
            if (k.startsWith(":")) return;
            for (String v : vs) respHeaders.add(new String[] {k, v});
        });
        respHeaders.sort((a, b) -> a[0].compareToIgnoreCase(b[0]));
        byte[] raw = resp.body() == null ? new byte[0] : resp.body();
        Charset cs = charset(resp.headers().firstValue("content-type").orElse(""));
        String fullBody = new String(raw, cs);
        // 자르기 전에 가립니다. 경계에 걸린 비밀값의 앞부분은 나중에 가릴 수 없습니다.
        byte[] maskedRaw = masker.mask(fullBody).getBytes(cs);
        boolean truncated = maskedRaw.length > MAX_BODY;
        String storedBody = new String(truncated ? Arrays.copyOf(maskedRaw, MAX_BODY) : maskedRaw, cs);

        Map<String, Object> rr = new LinkedHashMap<>();
        rr.put("status", resp.statusCode());
        rr.put("headers", headerRecords(respHeaders));
        rr.put("body", storedBody);
        rr.put("truncated", truncated);
        rr.put("size", raw.length);
        m.put("response", rr);

        ResponseData data = new ResponseData(resp.statusCode(), respHeaders, fullBody, timeMs);
        List<Object> assertions = new ArrayList<>();
        boolean allPass = true;
        List<Expectation> exps = new ArrayList<>();
        for (String e : def.expects) exps.add(Expectation.parse(e));
        if (exps.isEmpty()) exps.add(Expectation.implicit());
        for (Expectation e : exps) {
            AssertionResult ar = e.evaluate(data, masker::mask);
            allPass &= ar.pass();
            assertions.add(ar.toJson());
        }
        m.put("assertions", assertions);
        m.put("status", allPass ? "pass" : "fail");

        if (!def.captures.isEmpty()) {
            Object root = null;
            try {
                root = Json.parse(fullBody);
            } catch (Json.JsonException ignored) {
                // 아래에서 경고
            }
            List<Object> captured = new ArrayList<>();
            for (RequestDef.Capture c : def.captures) {
                JsonPath.Result r = root == null ? new JsonPath.Result(false, null) : JsonPath.eval(root, c.path());
                if (r.found() && r.value() != null) {
                    String v = r.value() instanceof String s ? s : Json.write(r.value());
                    captures.put(c.var(), v);
                    captured.add(c.var());
                } else {
                    captures.remove(c.var());
                    warnings.add("캡처 실패: " + c.var() + " = " + c.path() + " 값을 응답에서 찾지 못했습니다");
                }
            }
            m.put("captured", captured);
        }
        return m;
    }

    /** 중지로 취소한 요청: 결과를 모르므로 skipped 로 둡니다. */
    private static Map<String, Object> stoppedInFlight(Map<String, Object> m, long start) {
        m.put("timeMs", (System.nanoTime() - start) / 1_000_000);
        m.put("status", "skipped");
        m.put("error", "실행을 중지해서 응답을 기다리지 않았습니다");
        return m;
    }

    private static Map<String, Object> error(Map<String, Object> m, long start, String msg) {
        m.put("timeMs", (System.nanoTime() - start) / 1_000_000);
        m.put("status", "error");
        m.put("error", msg);
        return m;
    }

    private static final Pattern CHARSET = Pattern.compile("charset=\"?([\\w.:-]+)", Pattern.CASE_INSENSITIVE);

    private static Charset charset(String contentType) {
        Matcher mm = CHARSET.matcher(contentType);
        if (mm.find()) {
            try {
                return Charset.forName(mm.group(1));
            } catch (RuntimeException ignored) {
                // 기본값
            }
        }
        return StandardCharsets.UTF_8;
    }

    /**
     * "실패만 다시 실행" 대상: fail/error 요청과, 그 요청이 쓰는 @capture 변수를 만드는 앞 요청(재귀).
     */
    public List<String> rerunIds(String env, List<?> results) {
        Set<String> want = new LinkedHashSet<>();
        for (Object o : results) {
            Map<?, ?> r = (Map<?, ?>) o;
            Object st = r.get("status");
            if (("fail".equals(st) || "error".equals(st)) && ws.request(String.valueOf(r.get("requestId"))) != null) {
                want.add(String.valueOf(r.get("requestId")));
            }
        }
        List<RequestDef> all = ws.requests();
        List<String> work = new ArrayList<>(want);
        while (!work.isEmpty()) {
            String id = work.remove(work.size() - 1);
            RequestDef def = ws.request(id);
            int pos = all.indexOf(def);
            for (String var : captureVarsNeeded(def, env)) {
                for (int i = pos - 1; i >= 0; i--) {
                    RequestDef p = all.get(i);
                    if (p.captures.stream().anyMatch(c -> c.var().equals(var))) {
                        if (want.add(p.id)) work.add(p.id);
                        break;
                    }
                }
            }
        }
        return orderIds(want);
    }

    /**
     * 요청이 쓰는 변수 이름(파일 변수 안에서 쓰는 이름 포함, 동적 변수 제외).
     * 실행 중에는 @capture 값이 환경·파일 변수보다 우선하므로, 환경에 자리표시 값이 있어도 앞 요청이 만들 수 있는 변수입니다.
     */
    public Set<String> captureVarsNeeded(RequestDef def, String env) {
        Map<String, String> fv = ws.fileVars(def.file);
        Set<String> refs = new LinkedHashSet<>(Resolver.referenced(def.url));
        for (String[] h : def.headers) {
            refs.addAll(Resolver.referenced(h[0]));
            refs.addAll(Resolver.referenced(h[1]));
        }
        if (def.bodyFile == null) refs.addAll(Resolver.referenced(def.body));
        Set<String> out = new LinkedHashSet<>();
        List<String> work = new ArrayList<>(refs);
        while (!work.isEmpty()) {
            String n = work.remove(0);
            if (n.startsWith("$") || !out.add(n)) continue;
            if (fv.containsKey(n)) work.addAll(Resolver.referenced(fv.get(n)));
        }
        return out;
    }
}
