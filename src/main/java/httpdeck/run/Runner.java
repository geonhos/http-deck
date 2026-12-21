package httpdeck.run;

import httpdeck.assertion.Asserter;
import httpdeck.assertion.AssertionResult;
import httpdeck.assertion.Expectation;
import httpdeck.assertion.ResponseData;
import httpdeck.env.Environments;
import httpdeck.env.Masker;
import httpdeck.env.Variables;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.json.JsonPath;
import httpdeck.parse.Capture;
import httpdeck.parse.Header;
import httpdeck.parse.RequestSpec;
import httpdeck.store.ReceivedResponse;
import httpdeck.store.ResultEntry;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;
import httpdeck.store.SentRequest;

import java.io.IOException;
import java.net.ConnectException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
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
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Sends the requests of one run in order and records masked results. */
public final class Runner {
    public static final int MAX_BODY_BYTES = 256 * 1024;
    private static final int MAX_ACTUAL = 1000;
    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host", "upgrade");
    private static final Pattern CHARSET = Pattern.compile("(?i)charset=\"?([^;\"\\s]+)");
    private static final String STOPPED = "중지되어 실행하지 않았습니다.";

    private final Workspace workspace;
    private final Environments envs;
    private final String env;
    private final Map<String, String> overrides;
    private final Duration timeout;
    private final Masker masker;
    private final AtomicBoolean stop = new AtomicBoolean();

    public Runner(Workspace workspace, Environments envs, String env, Duration timeout) {
        this(workspace, envs, env, Map.of(), timeout);
    }

    /** @param overrides variables that beat file variables and the environment (profile vars, {@code --var}) */
    public Runner(Workspace workspace, Environments envs, String env, Map<String, String> overrides, Duration timeout) {
        this.workspace = workspace;
        this.envs = envs;
        this.env = env;
        this.overrides = Map.copyOf(overrides);
        this.timeout = timeout;
        this.masker = envs.masker();
    }

    /** A new running record with a pending entry per request. */
    public static RunRecord newRecord(String env, String scope, List<RequestSpec> requests) {
        RunRecord rec = new RunRecord();
        rec.startedAt = Instant.now();
        rec.id = RunStore.newRunId(rec.startedAt);
        rec.env = env;
        rec.scope = scope;
        for (RequestSpec r : requests) {
            rec.results.add(entryFor(rec.results.size(), r));
        }
        return rec;
    }

    private static ResultEntry entryFor(int index, RequestSpec r) {
        ResultEntry e = new ResultEntry();
        e.index = index;
        e.requestId = r.id();
        e.name = r.name();
        e.file = r.file();
        e.line = r.line();
        return e;
    }

    /** Asks the run to stop; the request in flight is cancelled and the rest become skipped. */
    public void stop() {
        stop.set(true);
    }

    /** Runs the requests (same order as the record's entries), calling {@code afterEach} after every result. */
    public void run(RunRecord rec, List<RequestSpec> requests, Consumer<RunRecord> afterEach) {
        long start = System.nanoTime();
        Map<String, String> captures = new HashMap<>();
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient following = client(cookies, HttpClient.Redirect.NORMAL);
        HttpClient notFollowing = client(cookies, HttpClient.Redirect.NEVER);
        try {
            for (int i = 0; i < requests.size(); i++) {
                RequestSpec spec = requests.get(i);
                ResultEntry entry = entryFor(i, spec);
                if (stop.get()) {
                    entry.status = "skipped";
                    entry.error = STOPPED;
                } else {
                    synchronized (rec) {
                        rec.current = spec.name();
                    }
                    execute(spec, entry, captures, spec.noRedirect() ? notFollowing : following);
                }
                synchronized (rec) {
                    entry.note = rec.results.get(i).note;
                    rec.results.set(i, entry);
                    rec.durationMs = (System.nanoTime() - start) / 1_000_000;
                }
                afterEach.accept(rec);
            }
        } finally {
            synchronized (rec) {
                rec.current = null;
                rec.durationMs = (System.nanoTime() - start) / 1_000_000;
                rec.state = stop.get() ? RunRecord.STOPPED : RunRecord.DONE;
            }
            following.shutdownNow();
            notFollowing.shutdownNow();
        }
    }

    private HttpClient client(CookieManager cookies, HttpClient.Redirect redirect) {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .followRedirects(redirect)
                .cookieHandler(cookies)
                .connectTimeout(timeout)
                .build();
    }

    private void execute(RequestSpec spec, ResultEntry entry, Map<String, String> captures, HttpClient client) {
        List<String> warnings = new ArrayList<>(spec.warnings());
        try {
            if (!spec.runnable()) {
                entry.status = "skipped";
                entry.error = spec.error().toString();
                return;
            }
            Variables vars = envs.variables(env, overrides, workspace.fileVars(spec), captures);
            Set<String> missing = new LinkedHashSet<>();
            String url = sub(vars, spec.url(), missing);
            List<Header> headers = new ArrayList<>();
            for (Header h : spec.headers()) {
                headers.add(new Header(sub(vars, h.name(), missing), sub(vars, h.value(), missing)));
            }
            String body = spec.body() == null ? null : sub(vars, spec.body(), missing);
            byte[] fileBody = null;
            if (spec.bodyFile() != null) {
                try {
                    fileBody = workspace.readBodyFile(spec);
                } catch (Workspace.OutsideRootException e) {
                    entry.request = sent(spec.method(), url, headers, "< " + spec.bodyFile());
                    fail(entry, "본문 파일을 읽지 않았습니다: " + spec.bodyFile() + " (" + e.getMessage() + ", 요청을 보내지 않았습니다)");
                    return;
                } catch (IOException e) {
                    entry.request = sent(spec.method(), url, headers, "< " + spec.bodyFile());
                    fail(entry, "본문 파일을 읽을 수 없습니다: " + spec.bodyFile());
                    return;
                }
                body = Workspace.bodyText(fileBody);
            }
            entry.request = sent(spec.method(), url, headers, body);
            if (!missing.isEmpty()) {
                fail(entry, "정의되지 않은 변수: " + String.join(", ", missing) + " (요청을 보내지 않았습니다)");
                return;
            }

            HttpRequest.Builder builder;
            try {
                builder = HttpRequest.newBuilder(URI.create(url));
            } catch (IllegalArgumentException e) {
                fail(entry, "URL이 잘못되었습니다: " + url);
                return;
            }
            builder.timeout(timeout);
            if ("HTTP/2".equals(spec.httpVersion()) || "HTTP/2.0".equals(spec.httpVersion())) {
                builder.version(HttpClient.Version.HTTP_2);
            }
            for (Header h : headers) {
                if (RESTRICTED.contains(h.name().toLowerCase(Locale.ROOT))) {
                    warnings.add("헤더 " + h.name() + "은(는) Java HTTP 클라이언트가 직접 정하므로 보내지 않았습니다.");
                    continue;
                }
                try {
                    builder.header(h.name(), h.value());
                } catch (IllegalArgumentException e) {
                    warnings.add("헤더 " + h.name() + "을(를) 보낼 수 없어 뺐습니다: " + e.getMessage());
                }
            }
            builder.method(spec.method(), fileBody != null ? HttpRequest.BodyPublishers.ofByteArray(fileBody)
                    : body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));

            long sentAt = System.nanoTime();
            HttpResponse<byte[]> response;
            CompletableFuture<HttpResponse<byte[]>> future = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            while (true) {
                if (stop.get()) {
                    future.cancel(true);
                    entry.status = "skipped";
                    entry.error = STOPPED;
                    return;
                }
                try {
                    response = future.get(100, TimeUnit.MILLISECONDS);
                    break;
                } catch (TimeoutException ignored) {
                    // poll the stop flag again
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    future.cancel(true);
                    fail(entry, "중단되었습니다.");
                    return;
                } catch (ExecutionException e) {
                    entry.timeMs = (System.nanoTime() - sentAt) / 1_000_000;
                    fail(entry, describe(e.getCause(), url));
                    return;
                }
            }
            long timeMs = (System.nanoTime() - sentAt) / 1_000_000;
            byte[] bytes = response.body() == null ? new byte[0] : response.body();
            Map<String, List<String>> headerMap = new HashMap<>();
            List<Header> respHeaders = new ArrayList<>();
            response.headers().map().forEach((k, values) -> {
                if (!k.startsWith(":")) {
                    headerMap.put(k, values);
                    values.forEach(v -> respHeaders.add(new Header(k, masker.mask(v))));
                }
            });
            respHeaders.sort((a, b) -> a.name().compareToIgnoreCase(b.name()));
            ResponseData data = new ResponseData(response.statusCode(), headerMap,
                    decode(bytes, bytes.length, charsetOf(headerMap)), timeMs);

            // Mask the whole body first and cut only afterwards, so a secret split by a limit cannot leak a prefix.
            String maskedBody = masker.maskBody(data.body());
            Asserter asserter = new Asserter(data);
            List<Expectation> expects = spec.expects().isEmpty() ? List.of(Expectation.implicitStatus()) : spec.expects();
            boolean passed = true;
            for (Expectation x : expects) {
                AssertionResult a = asserter.evaluate(x);
                passed &= a.passed();
                // A body assertion's actual is the body itself: show the masked body.
                String actual = x.kind() == Expectation.Kind.BODY ? maskedBody : masker.mask(a.actual());
                entry.assertions.add(new AssertionResult(a.text(), a.implicit(), a.passed(),
                        abbreviate(masker.mask(a.expected())), abbreviate(actual)));
            }
            for (Capture c : spec.captures()) {
                Object json = asserter.json();
                Object v = json == JsonPath.MISSING ? JsonPath.MISSING : c.path().eval(json);
                if (v == JsonPath.MISSING) {
                    warnings.add("캡처 실패: " + c.var() + " = " + c.path().text() + " 값을 응답에서 찾지 못했습니다.");
                } else {
                    captures.put(c.var(), v instanceof String s ? s : Json.write(v));
                }
            }
            String stored = maskedBody;
            byte[] storedBytes = stored.getBytes(StandardCharsets.UTF_8);
            boolean truncated = storedBytes.length > MAX_BODY_BYTES;
            if (truncated) {
                stored = decode(storedBytes, MAX_BODY_BYTES, StandardCharsets.UTF_8);
            }
            entry.response = new ReceivedResponse(response.statusCode(), respHeaders, stored, truncated);
            entry.timeMs = timeMs;
            entry.status = passed ? "pass" : "fail";
        } catch (RuntimeException | StackOverflowError e) {
            fail(entry, "내부 오류: " + e);
        } finally {
            for (String w : warnings) {
                entry.warnings.add(masker.mask(w));
            }
        }
    }

    private static String sub(Variables vars, String text, Set<String> missing) {
        Variables.Result r = vars.substitute(text);
        missing.addAll(r.missing());
        return r.text();
    }

    private SentRequest sent(String method, String url, List<Header> headers, String body) {
        List<Header> masked = new ArrayList<>();
        for (Header h : headers) {
            masked.add(new Header(masker.mask(h.name()), masker.mask(h.value())));
        }
        return new SentRequest(method, masker.mask(url), masked, masker.mask(body));
    }

    private void fail(ResultEntry entry, String message) {
        entry.status = "error";
        entry.error = masker.mask(message);
    }

    private String describe(Throwable cause, String url) {
        if (cause instanceof HttpTimeoutException) {
            return "시간 초과: " + timeout.toSeconds() + "초 안에 응답이 없었습니다.";
        }
        if (cause instanceof ConnectException) {
            return "연결할 수 없습니다: " + url;
        }
        return "요청 실패: " + cause;
    }

    private static String abbreviate(String s) {
        return s.length() <= MAX_ACTUAL ? s : s.substring(0, MAX_ACTUAL) + "…";
    }

    private static Charset charsetOf(Map<String, List<String>> headers) {
        Charset charset = StandardCharsets.UTF_8;
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey().equalsIgnoreCase("content-type") && !e.getValue().isEmpty()) {
                Matcher m = CHARSET.matcher(e.getValue().get(0));
                if (m.find()) {
                    try {
                        charset = Charset.forName(m.group(1));
                    } catch (IllegalArgumentException ignored) {
                        // unknown charset: keep UTF-8
                    }
                }
            }
        }
        return charset;
    }

    private static String decode(byte[] bytes, int length, Charset charset) {
        CharsetDecoder decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try {
            return decoder.decode(ByteBuffer.wrap(bytes, 0, length)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            return new String(bytes, 0, length, charset);
        }
    }
}
