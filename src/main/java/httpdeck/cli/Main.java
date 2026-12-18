package httpdeck.cli;

import httpdeck.env.Environments;
import httpdeck.group.Workspace;
import httpdeck.json.Json;
import httpdeck.run.RunState;
import httpdeck.run.Runner;
import httpdeck.store.Report;
import httpdeck.store.RunStore;
import httpdeck.web.WebServer;
import java.awt.Desktop;
import java.io.IOException;
import java.io.PrintStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 명령행: serve, run */
public final class Main {
    private Main() {}

    static final String USAGE = """
            사용법:
              java -jar httpdeck.jar serve <dir> [--port 7878] [--env <name>] [--timeout <초>] [--no-open]
              java -jar httpdeck.jar run <dir> --env <name> [--tag <tag>]... [--timeout <초>] [--report <file.html>]
            """;

    public static void main(String[] args) {
        PrintStream out = new PrintStream(System.out, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(System.err, true, StandardCharsets.UTF_8);
        if (args.length > 0 && args[0].equals("serve")) {
            int code = serve(args, out, err, true);
            if (code != 0) System.exit(code);
            return; // 서버 스레드가 프로세스를 살려 둡니다.
        }
        System.exit(run(args, out, err));
    }

    static final class Opts {
        String cmd, dir, env, report;
        int port = 7878;
        long timeout = 30;
        boolean noOpen;
        final List<String> tags = new ArrayList<>();
    }

    static Opts parse(String[] args) {
        if (args.length < 2) throw new IllegalArgumentException("명령과 폴더를 지정하세요.");
        Opts o = new Opts();
        o.cmd = args[0];
        o.dir = args[1];
        for (int i = 2; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--port" -> o.port = Integer.parseInt(value(args, ++i, a));
                case "--env" -> o.env = value(args, ++i, a);
                case "--timeout" -> o.timeout = Long.parseLong(value(args, ++i, a));
                case "--tag" -> o.tags.add(value(args, ++i, a));
                case "--report" -> o.report = value(args, ++i, a);
                case "--no-open" -> o.noOpen = true;
                default -> throw new IllegalArgumentException("알 수 없는 옵션: " + a);
            }
        }
        if (o.timeout <= 0) throw new IllegalArgumentException("--timeout 은 1 이상이어야 합니다.");
        return o;
    }

    private static String value(String[] args, int i, String opt) {
        if (i >= args.length) throw new IllegalArgumentException(opt + " 뒤에 값이 필요합니다.");
        return args[i];
    }

    /** serve 를 시작합니다. 성공하면 0 을 돌려주고 서버는 계속 돕니다. */
    public static int serve(String[] args, PrintStream out, PrintStream err, boolean allowOpen) {
        Opts o;
        try {
            o = parse(args);
        } catch (IllegalArgumentException e) {
            err.println("오류: " + e.getMessage());
            err.print(USAGE);
            return 2;
        }
        Path dir = Path.of(o.dir).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) {
            err.println("오류: 폴더가 없습니다: " + dir);
            return 2;
        }
        try {
            WebServer s = new WebServer(dir, Duration.ofSeconds(o.timeout), o.env);
            int port = s.start(o.port);
            String url = "http://127.0.0.1:" + port + "/";
            out.println("http-deck: " + dir);
            out.println("열린 주소: " + url + "   (Ctrl+C 로 종료)");
            if (allowOpen && !o.noOpen) openBrowser(url, err);
            return 0;
        } catch (IOException e) {
            err.println("오류: 서버를 열 수 없습니다 (포트 " + o.port + "): " + e.getMessage());
            return 2;
        }
    }

    private static void openBrowser(String url, PrintStream err) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
                return;
            }
        } catch (Exception ignored) {
            // 아래 명령으로 시도
        }
        String os = System.getProperty("os.name", "").toLowerCase();
        String[] cmd = os.contains("mac") ? new String[] {"open", url}
                : os.contains("win") ? new String[] {"rundll32", "url.dll,FileProtocolHandler", url}
                : new String[] {"xdg-open", url};
        try {
            new ProcessBuilder(cmd).start();
        } catch (IOException e) {
            err.println("브라우저를 열지 못했습니다. 직접 여세요: " + url);
        }
    }

    private static final Map<String, String> LABEL = Map.of("pass", "● 통과", "fail", "✕ 실패", "error", "⚠ 오류", "skipped", "– 건너뜀");

    /** run 명령. 종료 코드: 실패·오류가 있으면 1, 아니면 0, 사용법 오류는 2. */
    @SuppressWarnings("unchecked")
    public static int run(String[] args, PrintStream out, PrintStream err) {
        Opts o;
        try {
            o = parse(args);
            if (!o.cmd.equals("run")) throw new IllegalArgumentException("알 수 없는 명령: " + o.cmd);
        } catch (IllegalArgumentException e) {
            err.println("오류: " + e.getMessage());
            err.print(USAGE);
            return 2;
        }
        Path dir = Path.of(o.dir).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) {
            err.println("오류: 폴더가 없습니다: " + dir);
            return 2;
        }
        Workspace ws = Workspace.load(dir);
        Environments envs = Environments.load(dir);
        if (o.env == null && !envs.names().isEmpty()) {
            err.println("오류: --env 로 환경을 지정하세요. 가능한 환경: " + String.join(", ", envs.names()));
            return 2;
        }
        if (o.env != null && !envs.names().contains(o.env)) {
            err.println("오류: 없는 환경입니다: " + o.env + (envs.names().isEmpty()
                    ? " (환경 파일 " + Environments.PUBLIC_FILE + " 이 없습니다)"
                    : ". 가능한 환경: " + String.join(", ", envs.names())));
            return 2;
        }
        for (Map<String, Object> e : ws.errors()) {
            err.println("파싱 오류 " + e.get("file") + ":" + e.get("line") + " — " + e.get("message"));
        }
        Runner runner = new Runner(ws, envs, Duration.ofSeconds(o.timeout));
        List<String> ids = runner.idsForTags(o.tags);
        if (ids.isEmpty()) {
            out.println("실행할 요청이 없습니다.");
            return 0;
        }
        String scope = o.tags.isEmpty() ? "전체" : "태그: " + String.join(", ", o.tags);
        RunState state = new RunState(o.env, "명령행 " + scope, ids);
        RunStore store = new RunStore(dir);
        out.println("실행: " + ids.size() + "개 요청, 환경 " + (o.env == null ? "없음" : o.env));
        int[] printed = {0};
        runner.execute(state, s -> {
            List<Object> results = (List<Object>) s.toJson().get("results");
            while (printed[0] < results.size()) {
                Map<String, Object> r = (Map<String, Object>) results.get(printed[0]++);
                StringBuilder line = new StringBuilder();
                line.append(String.format("%-8s %s  (%s:%s, %s ms)", LABEL.get(String.valueOf(r.get("status"))), r.get("name"), r.get("file"), r.get("line"), r.get("timeMs")));
                if (r.get("error") != null) line.append("\n         ").append(r.get("error"));
                for (Object a : (List<Object>) r.get("assertions")) {
                    Map<String, Object> am = (Map<String, Object>) a;
                    if (!Boolean.TRUE.equals(am.get("pass"))) {
                        line.append("\n         ✕ ").append(am.get("expr")).append(" — 기대 ").append(am.get("expected")).append(", 실제 ").append(am.get("actual"));
                    }
                }
                out.println(line);
            }
        });
        Path saved = store.save(state);
        Map<String, Object> json = state.toJson();
        Map<String, Object> counts = (Map<String, Object>) json.get("counts");
        out.printf("통과 %s · 실패 %s · 오류 %s · 건너뜀 %s · %.1f초%n", counts.get("pass"), counts.get("fail"), counts.get("error"),
                counts.get("skipped"), state.toJson().get("durationMs") instanceof Long l ? l / 1000.0 : 0.0);
        out.println("실행 기록: " + saved);
        if (o.report != null) {
            Map<String, Object> run = (Map<String, Object>) Json.parse(Json.write(json));
            String html = envs.masker().mask(Report.html(run, RunStore.compare(run, store.all()), envs.masker()));
            try {
                Path rp = Path.of(o.report);
                if (rp.getParent() != null) Files.createDirectories(rp.getParent());
                Files.writeString(rp, html);
                out.println("리포트: " + rp.toAbsolutePath());
            } catch (IOException e) {
                err.println("오류: 리포트를 쓸 수 없습니다: " + e.getMessage());
                return 2;
            }
        }
        long bad = ((Number) counts.get("fail")).longValue() + ((Number) counts.get("error")).longValue();
        return bad > 0 ? 1 : 0;
    }

}
