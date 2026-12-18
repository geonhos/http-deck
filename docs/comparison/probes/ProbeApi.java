import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Fake API for the http-deck defect probes. JDK only.
 *
 * <pre>java ProbeApi.java [port]   (default 18091)</pre>
 *
 * Admin: /__admin/broken, /__admin/recovered, /__admin/state, /__admin/log, /__admin/log/reset
 */
public class ProbeApi {
    static volatile boolean broken = false;
    /** Bumped on every switch to recovered; tokens from an older epoch are rejected. */
    static final AtomicInteger epoch = new AtomicInteger();
    static final AtomicInteger tokenSeq = new AtomicInteger();
    static final Map<String, Integer> tokenEpoch = new ConcurrentHashMap<>();
    static final List<String> log = new ArrayList<>();

    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 18091;
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.setExecutor(Executors.newFixedThreadPool(8));
        server.createContext("/", ProbeApi::handle);
        server.start();
        System.out.println("ProbeApi on http://127.0.0.1:" + port);
    }

    static void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            ex.getRequestBody().readAllBytes();
            if (path.startsWith("/__admin/")) {
                admin(ex, path);
                return;
            }
            synchronized (log) {
                log.add(method + " " + ex.getRequestURI());
            }
            switch (path) {
                case "/ok" -> send(ex, 200, "{\"ok\":true}");
                // D1: secret a/b-secret with JSON-escaped slash (literal backslash before the slash)
                case "/d1/slash" -> send(ex, 200, "{\"p\":\"a\\/b-secret\"}");
                // D1: secret pässwörd as raw UTF-8
                case "/d1/utf8" -> send(ex, 200, "{\"q\":\"pässwörd\"}");
                // D1 extra: secret pässwörd as \\u escapes
                case "/d1/uescape" -> send(ex, 200, "{\"q\":\"p\\u00e4ssw\\u00f6rd\"}");
                // D5a: secret p&ss+w'rd as Go's encoding/json writes it (only & escaped, as backslash-u0026), body and header
                case "/d5a" -> {
                    ex.getResponseHeaders().set("X-Echo", "p\\u0026ss+w'rd");
                    send(ex, 200, "{\"t\":\"p\\u0026ss+w'rd\"}");
                }
                // D5b: secret p&ss+w'rd as .NET System.Text.Json writes it (&, + and ' escaped as backslash-u sequences), body and header
                case "/d5b" -> {
                    ex.getResponseHeaders().set("X-Echo", "p\\u0026ss\\u002Bw\\u0027rd");
                    send(ex, 200, "{\"t\":\"p\\u0026ss\\u002Bw\\u0027rd\"}");
                }
                // D6: pässwörd percent-encoded with mixed hex case, 201 so no redirect is followed
                case "/d6" -> {
                    ex.getResponseHeaders().set("Location", "/landing?v=p%C3%a4ssw%C3%b6rd");
                    send(ex, 201, "{\"u\":\"p%C3%a4ssw%C3%b6rd\"}");
                }
                // D8: top-level JSON string, escaped in the .NET form
                case "/d8" -> send(ex, 200, "\"p\\u0026ss\\u002Bw\\u0027rd\"");
                // D10: plain secret echoed as is
                case "/d10" -> {
                    ex.getResponseHeaders().set("X-Echo", "plain-s3cret-10");
                    send(ex, 200, "{\"v\":\"plain-s3cret-10\"}");
                }
                // D4: login issues a token bound to the current epoch
                case "/login" -> {
                    String token = "tok-" + tokenSeq.incrementAndGet();
                    tokenEpoch.put(token, epoch.get());
                    send(ex, 200, "{\"token\":\"" + token + "\"}");
                }
                case "/protected" -> {
                    if (broken) {
                        send(ex, 503, "{\"error\":\"broken\"}");
                        return;
                    }
                    String auth = ex.getRequestHeaders().getFirst("Authorization");
                    String token = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : null;
                    Integer e = token == null ? null : tokenEpoch.get(token);
                    if (e == null || e != epoch.get()) {
                        send(ex, 401, "{\"error\":\"bad token\",\"got\":\"" + (auth == null ? "" : auth) + "\"}");
                    } else {
                        send(ex, 200, "{\"me\":\"qa\"}");
                    }
                }
                // D9: about 5000-deep nested array, about 10 KB
                case "/deep" -> send(ex, 200, "[".repeat(5000) + "]".repeat(5000));
                default -> send(ex, 404, "{\"error\":\"not found\"}");
            }
        }
    }

    static void admin(HttpExchange ex, String path) throws IOException {
        switch (path) {
            case "/__admin/broken" -> {
                broken = true;
                send(ex, 200, state());
            }
            case "/__admin/recovered" -> {
                broken = false;
                epoch.incrementAndGet();
                send(ex, 200, state());
            }
            case "/__admin/state" -> send(ex, 200, state());
            case "/__admin/log" -> {
                StringBuilder sb = new StringBuilder();
                synchronized (log) {
                    for (String line : log) {
                        sb.append(line).append('\n');
                    }
                }
                ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                byte[] b = sb.toString().getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, b.length == 0 ? -1 : b.length);
                if (b.length > 0) {
                    try (OutputStream os = ex.getResponseBody()) {
                        os.write(b);
                    }
                }
            }
            case "/__admin/log/reset" -> {
                synchronized (log) {
                    log.clear();
                }
                send(ex, 200, state());
            }
            default -> send(ex, 404, "{\"error\":\"not found\"}");
        }
    }

    static String state() {
        return "{\"broken\":" + broken + ",\"epoch\":" + epoch.get() + "}";
    }

    static void send(HttpExchange ex, int status, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }
}
