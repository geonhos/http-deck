package httpdeck.testing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** examples/ 를 임시 폴더로 복사하고 baseUrl 을 테스트용 가짜 API 주소로 바꿉니다. */
public final class Examples {
    private Examples() {}

    public static Path copy(Fake api) throws IOException {
        Path src = Path.of("examples");
        Path dst = Files.createTempDirectory("hdexamples");
        try (Stream<Path> s = Files.walk(src)) {
            for (Path p : s.toList()) {
                Path t = dst.resolve(src.relativize(p).toString());
                if (Files.isDirectory(p)) Files.createDirectories(t);
                else if (!p.toString().contains(".httpdeck")) Files.copy(p, t);
            }
        }
        Path env = dst.resolve("http-client.env.json");
        Files.writeString(env, Files.readString(env).replace("http://127.0.0.1:8089", api.base()));
        return dst;
    }

    public static String readAll(Path dir) throws IOException {
        StringBuilder sb = new StringBuilder();
        if (!Files.exists(dir)) return "";
        try (Stream<Path> s = Files.walk(dir)) {
            for (Path p : s.filter(Files::isRegularFile).toList()) sb.append(Files.readString(p)).append('\n');
        }
        return sb.toString();
    }
}
