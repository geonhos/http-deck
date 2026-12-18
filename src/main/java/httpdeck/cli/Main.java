package httpdeck.cli;

import httpdeck.group.Workspace;
import httpdeck.parse.RequestSpec;
import httpdeck.run.RunManager;
import httpdeck.store.Report;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;
import httpdeck.web.WebServer;

import java.awt.Desktop;
import java.io.IOException;
import java.io.PrintStream;
import java.net.BindException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Command line entry point: {@code serve} and {@code run}. */
public final class Main {
    static final String USAGE = """
            사용법:
              java -jar httpdeck.jar serve <dir> [--port 7878] [--env <name>] [--timeout <초>] [--no-open]
              java -jar httpdeck.jar run <dir> --env <name> [--tag <tag>]... [--timeout <초>] [--report <file.html>]
            """;

    private Main() {}

    public static void main(String[] args) {
        System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(System.err, true, StandardCharsets.UTF_8));
        int code;
        try {
            code = run(args);
        } catch (UsageError e) {
            System.err.println("오류: " + e.getMessage());
            System.err.print(USAGE);
            code = 2;
        }
        if (code >= 0) {
            System.exit(code);
        }
    }

    static final class UsageError extends RuntimeException {
        UsageError(String m) {
            super(m);
        }
    }

    /** Parsed options. */
    static final class Options {
        String command;
        Path dir;
        int port = 7878;
        String env;
        List<String> tags = new ArrayList<>();
        int timeoutSec = 30;
        boolean noOpen;
        Path report;
    }

    static Options parse(String[] args) {
        if (args.length == 0 || args[0].equals("-h") || args[0].equals("--help")) {
            throw new UsageError("명령을 지정하세요");
        }
        Options o = new Options();
        o.command = args[0];
        if (!o.command.equals("serve") && !o.command.equals("run")) {
            throw new UsageError("알 수 없는 명령입니다: " + o.command);
        }
        for (int i = 1; i < args.length; i++) {
            String a = args[i];
            switch (a) {
                case "--port" -> o.port = intArg(args, ++i, "--port");
                case "--env" -> o.env = strArg(args, ++i, "--env");
                case "--tag" -> o.tags.add(strArg(args, ++i, "--tag"));
                case "--timeout" -> o.timeoutSec = intArg(args, ++i, "--timeout");
                case "--no-open" -> o.noOpen = true;
                case "--report" -> o.report = Path.of(strArg(args, ++i, "--report"));
                default -> {
                    if (a.startsWith("--")) {
                        throw new UsageError("알 수 없는 옵션입니다: " + a);
                    }
                    if (o.dir != null) {
                        throw new UsageError("폴더는 하나만 지정합니다: " + a);
                    }
                    o.dir = Path.of(a);
                }
            }
        }
        if (o.dir == null) {
            throw new UsageError(".http 폴더를 지정하세요");
        }
        if (!Files.isDirectory(o.dir)) {
            throw new UsageError("폴더가 없습니다: " + o.dir.toAbsolutePath());
        }
        if (o.port < 0 || o.port > 65535) {
            throw new UsageError("--port는 0~65535 사이여야 합니다");
        }
        if (o.timeoutSec <= 0) {
            throw new UsageError("--timeout은 1 이상이어야 합니다");
        }
        if (o.command.equals("run") && o.env == null) {
            throw new UsageError("run에는 --env가 필요합니다");
        }
        return o;
    }

    private static String strArg(String[] args, int i, String name) {
        if (i >= args.length) {
            throw new UsageError(name + " 뒤에 값이 필요합니다");
        }
        return args[i];
    }

    private static int intArg(String[] args, int i, String name) {
        try {
            return Integer.parseInt(strArg(args, i, name));
        } catch (NumberFormatException e) {
            throw new UsageError(name + " 값은 숫자여야 합니다");
        }
    }

    /** Returns the exit code, or -1 to keep running (serve). */
    static int run(String[] args) {
        Options o = parse(args);
        return o.command.equals("serve") ? serve(o) : runCommand(o);
    }

    private static int serve(Options o) {
        Path dir = o.dir.toAbsolutePath().normalize();
        WebServer server = new WebServer(dir, o.env, Duration.ofSeconds(o.timeoutSec));
        int port;
        try {
            port = server.start(o.port);
        } catch (BindException e) {
            System.err.println("오류: 포트 " + o.port + "를 쓸 수 없습니다. --port로 다른 포트를 지정하세요.");
            return 1;
        } catch (IOException e) {
            System.err.println("오류: 서버를 열 수 없습니다: " + e.getMessage());
            return 1;
        }
        String url = "http://127.0.0.1:" + port + "/";
        System.out.println("http-deck: " + dir);
        System.out.println("열린 주소: " + url);
        System.out.println("멈추려면 Ctrl+C를 누르세요.");
        if (!o.noOpen) {
            openBrowser(url);
        }
        return -1;
    }

    private static void openBrowser(String url) {
        try {
            String os = System.getProperty("os.name", "").toLowerCase();
            if (os.contains("mac")) {
                new ProcessBuilder("open", url).start();
            } else if (os.contains("win")) {
                new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url).start();
            } else if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI.create(url));
            } else {
                new ProcessBuilder("xdg-open", url).start();
            }
        } catch (IOException | RuntimeException e) {
            System.out.println("브라우저를 열지 못했습니다. 위 주소를 직접 여세요.");
        }
    }

    private static int runCommand(Options o) {
        Path dir = o.dir.toAbsolutePath().normalize();
        Workspace ws = Workspace.load(dir);
        if (ws.env.names().isEmpty()) {
            System.err.println("참고: 환경 파일(http-client.env.json)이 없거나 비어 있습니다. 환경 변수 없이 실행합니다.");
        } else if (!ws.env.has(o.env)) {
            System.err.println("오류: 환경 '" + o.env + "'이(가) 없습니다. 있는 환경: " + String.join(", ", ws.env.names()));
            return 2;
        }
        for (String e : ws.env.errors) {
            System.err.println("환경 파일 오류: " + e);
        }
        for (RequestSpec.Problem p : ws.errors) {
            System.err.println("파싱 오류: " + p.where() + " " + p.message());
        }
        List<RequestSpec> specs = ws.byTags(o.tags);
        if (specs.isEmpty()) {
            System.err.println(ws.requests.isEmpty()
                    ? "오류: " + dir + " 에 .http 파일이 없습니다"
                    : "오류: 태그 " + o.tags + " 에 해당하는 요청이 없습니다");
            return 1;
        }
        String scope = o.tags.isEmpty() ? "전체" : "태그: " + String.join(", ", o.tags);
        RunStore store = new RunStore(dir);
        RunManager manager = new RunManager(() -> ws, store, Duration.ofSeconds(o.timeoutSec));
        RunRecord run;
        try {
            run = manager.runNow(o.env, scope, specs);
        } catch (Exception e) {
            System.err.println("오류: 실행하지 못했습니다: " + e);
            return 1;
        } finally {
            manager.shutdown();
        }
        Map<String, String> compare = store.compare(run);
        synchronized (run) {
            for (Map<String, Object> r : run.results) {
                String status = (String) r.get("status");
                StringBuilder line = new StringBuilder();
                line.append(pad(Report.statusText(status), 7)).append(' ')
                        .append(r.get("file")).append(':').append(r.get("line")).append(' ')
                        .append(r.get("name"));
                if (r.get("responseCode") != null) {
                    line.append("  [").append(r.get("responseCode")).append(", ").append(r.get("timeMs")).append("ms]");
                }
                String cmp = compare.get((String) r.get("id"));
                if ("new-fail".equals(cmp)) {
                    line.append("  ▼ 새 실패");
                } else if ("recovered".equals(cmp)) {
                    line.append("  ▲ 복구");
                }
                System.out.println(line);
                if (r.get("error") != null && !"pass".equals(status)) {
                    System.out.println("        " + r.get("error"));
                }
                Object asserts = r.get("assertions");
                if (asserts instanceof List<?> l) {
                    for (Object a : l) {
                        Map<?, ?> m = (Map<?, ?>) a;
                        if (!Boolean.TRUE.equals(m.get("passed"))) {
                            System.out.println("        ✕ " + m.get("expression") + " — 기대: " + m.get("expected")
                                    + ", 실제: " + m.get("actual"));
                        }
                    }
                }
            }
        }
        Map<String, Integer> c = run.counts();
        System.out.println();
        System.out.println("통과 " + c.get("pass") + " · 실패 " + c.get("fail") + " · 오류 " + c.get("error")
                + " · 건너뜀 " + c.get("skipped") + " · " + Report.seconds(run.durationMs));
        System.out.println("실행 기록: " + store.fileOf(run));
        if (o.report != null) {
            try {
                Path parent = o.report.toAbsolutePath().getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                Files.writeString(o.report, Report.html(run, compare), StandardCharsets.UTF_8);
                System.out.println("리포트: " + o.report.toAbsolutePath());
            } catch (IOException e) {
                System.err.println("오류: 리포트를 쓰지 못했습니다: " + e.getMessage());
                return 1;
            }
        }
        return run.hasFailures() ? 1 : 0;
    }

    private static String pad(String s, int n) {
        return s.length() >= n ? s : s + " ".repeat(n - s.length());
    }
}
