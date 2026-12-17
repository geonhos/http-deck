package httpdeck.tests;

import fakeapi.FakeApi;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** Shared integration-test setup: the fake API and a copy of examples/ pointing at it. */
final class Fixture {
    static final String[] SECRETS = {FakeApi.PASSWORD, FakeApi.API_KEY};

    private Fixture() {}

    static Path jar() {
        return Path.of(System.getProperty("httpdeck.jar", "dist/httpdeck.jar"));
    }

    static Path examples() {
        return Path.of(System.getProperty("httpdeck.examples", "examples"));
    }

    static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    /** Copies examples/ to a temp dir and points the dev environment at the given base URL. */
    static Path copyExamples(String baseUrl) throws IOException {
        Path src = examples();
        Path dst = Files.createTempDirectory("httpdeck-examples");
        try (Stream<Path> s = Files.walk(src)) {
            for (Path p : (Iterable<Path>) s::iterator) {
                Path rel = src.relativize(p);
                if (rel.toString().startsWith(".httpdeck")) {
                    continue;
                }
                Path t = dst.resolve(rel.toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(t);
                } else {
                    Files.copy(p, t);
                }
            }
        }
        Path env = dst.resolve("http-client.env.json");
        String text = Files.readString(env, StandardCharsets.UTF_8);
        Files.writeString(env, text.replace("http://127.0.0.1:18080", baseUrl).replace("\"slowMs\": 3000", "\"slowMs\": 200"),
                StandardCharsets.UTF_8);
        return dst;
    }

    record Result(int code, String out) {}

    static Result runJar(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(java(), "-jar", jar().toString()));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!p.waitFor(120, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new AssertionError("timeout: " + String.join(" ", args));
        }
        return new Result(p.exitValue(), out);
    }

    static List<Path> runFiles(Path deck) throws IOException {
        Path runs = deck.resolve(".httpdeck/runs");
        if (!Files.isDirectory(runs)) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(runs)) {
            return s.filter(p -> p.toString().endsWith(".json")).sorted().toList();
        }
    }

    static String readAll(List<Path> files) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Path p : files) {
            sb.append(Files.readString(p, StandardCharsets.UTF_8)).append('\n');
        }
        return sb.toString();
    }

    static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // best effort
        }
    }
}
