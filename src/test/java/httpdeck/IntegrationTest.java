package httpdeck;

import static httpdeck.testing.Assert.*;

import httpdeck.cli.Main;
import httpdeck.testing.Examples;
import httpdeck.testing.Fake;
import httpdeck.testing.Test;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** 가짜 API 를 띄우고 examples/ 에 run 명령을 실행합니다. */
public class IntegrationTest {
    record Out(int code, String out, String err) {}

    static Out run(String... args) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(), e = new ByteArrayOutputStream();
        int code = Main.run(args, new PrintStream(o, true, StandardCharsets.UTF_8), new PrintStream(e, true, StandardCharsets.UTF_8));
        return new Out(code, o.toString(StandardCharsets.UTF_8), e.toString(StandardCharsets.UTF_8));
    }

    @Test
    public void smokePassesWithExitZero() throws Exception {
        try (Fake api = Fake.start()) {
            Path dir = Examples.copy(api);
            Out r = run("run", dir.toString(), "--env", "dev", "--tag", "smoke");
            eq(0, r.code(), r.out() + r.err());
            contains(r.out(), "통과 4 · 실패 0 · 오류 0 · 건너뜀 0");
            isTrue(Files.list(dir.resolve(".httpdeck/runs")).count() == 1, "run file saved");
        }
    }

    @Test
    public void fullRunInBrokenModeFailsWithExitOneAndHidesSecrets() throws Exception {
        try (Fake api = Fake.start()) {
            api.setBroken(true);
            Path dir = Examples.copy(api);
            Path report = dir.resolve("out/report.html");
            Out r = run("run", dir.toString(), "--env", "dev", "--report", report.toString(), "--timeout", "10");
            eq(1, r.code(), r.out() + r.err());
            contains(r.out(), "✕ 실패");
            contains(r.out(), "정의되지 않은 변수: ownerId, traceId");
            contains(r.err(), "broken.http:6");
            contains(r.out(), "– 건너뜀");
            String runs = Examples.readAll(dir.resolve(".httpdeck/runs"));
            String html = Files.readString(report);
            for (String secret : new String[] {Fake.constant("PASSWORD"), Fake.constant("API_KEY")}) {
                notContains(runs, secret);
                notContains(html, secret);
                notContains(r.out(), secret);
            }
            contains(runs, "\"X-Api-Key\"");
            contains(html, "실패 목록");
            notContains(html, "<script");
            notContains(html, " src=");
            notContains(html, "<link");
            notContains(html, "@import");
        }
    }

    @Test
    public void exitCodes() throws Exception {
        try (Fake api = Fake.start()) {
            Path dir = Examples.copy(api);
            eq(0, run("run", dir.toString(), "--env", "dev", "--tag", "nothing-has-this").code());
            eq(2, run("run", dir.toString()).code(), "env required when env files exist");
            eq(2, run("run", dir.toString(), "--env", "nope").code());
            eq(2, run("run", dir.resolve("missing").toString(), "--env", "dev").code());
            eq(1, run("run", dir.toString(), "--env", "dev", "--tag", "slow", "--timeout", "1").code(), "timeout is error");
        }
    }
}
