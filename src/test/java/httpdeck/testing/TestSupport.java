package httpdeck.testing;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** Helpers shared by integration tests. */
public final class TestSupport {
    public static final String PASSWORD = "S3CRET-deck-pw-7731";
    public static final String API_KEY = "KEY-deck-private-4410";

    private TestSupport() {
    }

    /** Starts examples/FakeApi.java (compiled into the test classes) on a free port. */
    public static HttpServer startFakeApi() throws Exception {
        return (HttpServer) Class.forName("FakeApi").getMethod("start", int.class).invoke(null, 0);
    }

    public static Path examplesDir() {
        return Path.of(System.getProperty("httpdeck.examples", "examples")).toAbsolutePath();
    }

    /** Copies examples/ (without .httpdeck/ and Java sources) to a temp dir with baseUrl pointing at the port. */
    public static Path copyExamples(int port) throws IOException {
        Path src = examplesDir();
        Path dst = Files.createTempDirectory("httpdeck-examples");
        try (Stream<Path> files = Files.walk(src)) {
            files.forEach(p -> {
                Path rel = src.relativize(p);
                if (rel.toString().startsWith(".httpdeck") || p.toString().endsWith(".java")) {
                    return;
                }
                try {
                    Path target = dst.resolve(rel.toString());
                    if (Files.isDirectory(p)) {
                        Files.createDirectories(target);
                    } else {
                        Files.copy(p, target);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
        Path env = dst.resolve("http-client.env.json");
        Files.writeString(env, Files.readString(env).replace("127.0.0.1:8089", "127.0.0.1:" + port));
        return dst;
    }

    public static Path tempDir() throws IOException {
        return Files.createTempDirectory("httpdeck-test");
    }

    public static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    public static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    /** Sends a plain HTTP request and returns the response as text. */
    public static HttpResponse<String> http(String method, String url, String body) throws Exception {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url))
                    .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
            if (!method.equals("GET") && !method.equals("HEAD")) {
                b.header("Content-Type", "application/json");
            }
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
    }
}
