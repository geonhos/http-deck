package httpdeck.cli;

import httpdeck.assertion.AssertionResult;
import httpdeck.env.Environments;
import httpdeck.env.Masker;
import httpdeck.group.Profiles;
import httpdeck.group.Profiles.ProfileException;
import httpdeck.group.Workspace;
import httpdeck.parse.RequestSpec;
import httpdeck.run.Runner;
import httpdeck.store.ReportWriter;
import httpdeck.store.ResultEntry;
import httpdeck.store.RunRecord;
import httpdeck.store.RunStore;
import httpdeck.web.WebServer;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.BindException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Command line entry point: {@code serve} and {@code run}. */
public final class Main {
    private static final String USAGE = """
            사용법:
              java -jar httpdeck.jar serve <dir> [--port 7878] [--env <name>] [--timeout <초>] [--no-open]
              java -jar httpdeck.jar run <dir> [--env <name>] [--profile <name>] [--var <name=value>]... [--tag <tag>]... [--timeout <초>] [--report <file.html>]
              (run은 --env나 프로필의 env 중 하나가 필요합니다. --env가 프로필의 env보다 우선합니다.)""";

    private static final PrintStream OUT = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
    private static final PrintStream ERR = new PrintStream(new FileOutputStream(FileDescriptor.err), true, StandardCharsets.UTF_8);

    /** Wrong arguments: exit code 2. */
    private static final class UsageException extends Exception {
        UsageException(String message) {
            super(message);
        }
    }

    private Main() {
    }

    public static void main(String[] args) {
        int code;
        try {
            code = execute(args);
        } catch (UsageException e) {
            ERR.println("오류: " + e.getMessage());
            ERR.println(USAGE);
            code = 2;
        } catch (ProfileException e) {
            ERR.println("오류: " + e.getMessage());
            code = 2;
        } catch (Exception e) {
            ERR.println("오류: " + e.getMessage());
            code = 1;
        }
        if (code >= 0) {
            System.exit(code);
        }
    }

    /** Returns the exit code, or -1 to keep running (serve). */
    private static int execute(String[] args) throws Exception {
        if (args.length == 0 || args[0].equals("-h") || args[0].equals("--help")) {
            OUT.println(USAGE);
            return args.length == 0 ? 2 : 0;
        }
        String command = args[0];
        if (!command.equals("serve") && !command.equals("run")) {
            throw new UsageException("알 수 없는 명령입니다: " + command);
        }
        if (args.length < 2 || args[1].startsWith("--")) {
            throw new UsageException("폴더를 지정하세요.");
        }
        Path dir = Path.of(args[1]).toAbsolutePath().normalize();
        if (!Files.isDirectory(dir)) {
            throw new UsageException("폴더가 없습니다: " + dir);
        }
        int port = 7878;
        String env = null;
        int timeoutSec = 30;
        boolean open = true;
        String report = null;
        String profile = null;
        Map<String, String> vars = new LinkedHashMap<>();
        List<String> tags = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            String opt = args[i];
            switch (opt) {
                case "--no-open" -> {
                    if (!command.equals("serve")) {
                        throw new UsageException("--no-open은 serve에서만 씁니다.");
                    }
                    open = false;
                }
                case "--port" -> {
                    if (!command.equals("serve")) {
                        throw new UsageException("--port는 serve에서만 씁니다.");
                    }
                    port = intArg(args, ++i, opt, 0, 65535);
                }
                case "--env" -> env = value(args, ++i, opt);
                case "--timeout" -> timeoutSec = intArg(args, ++i, opt, 1, 3600);
                case "--tag" -> {
                    if (!command.equals("run")) {
                        throw new UsageException("--tag는 run에서만 씁니다.");
                    }
                    tags.add(value(args, ++i, opt));
                }
                case "--profile" -> {
                    if (!command.equals("run")) {
                        throw new UsageException("--profile은 run에서만 씁니다.");
                    }
                    profile = value(args, ++i, opt);
                }
                case "--var" -> {
                    if (!command.equals("run")) {
                        throw new UsageException("--var는 run에서만 씁니다.");
                    }
                    String kv = value(args, ++i, opt);
                    int eq = kv.indexOf('=');
                    if (eq < 1) {
                        throw new UsageException("--var는 name=value 형식이어야 합니다: " + kv);
                    }
                    vars.put(kv.substring(0, eq), kv.substring(eq + 1));
                }
                case "--report" -> {
                    if (!command.equals("run")) {
                        throw new UsageException("--report는 run에서만 씁니다.");
                    }
                    report = value(args, ++i, opt);
                }
                default -> throw new UsageException("알 수 없는 옵션입니다: " + opt);
            }
        }
        Duration timeout = Duration.ofSeconds(timeoutSec);
        if (command.equals("serve")) {
            return serve(dir, port, env, timeout, open);
        }
        Profiles.Profile selected = null;
        if (profile != null) {
            Profiles profiles = Profiles.load(dir);
            selected = profiles.get(profile);
            if (selected == null) {
                throw new UsageException("프로필 '" + profile + "'이(가) 없습니다. 사용할 수 있는 프로필: "
                        + (profiles.names().isEmpty() ? "(없음; " + Profiles.FILE + " 필요)" : String.join(", ", profiles.names())));
            }
        }
        if (env == null && selected != null) {
            env = selected.env();
        }
        if (env == null) {
            throw new UsageException("run에는 --env <name>이 필요합니다. (프로필에 env가 있으면 생략할 수 있습니다.)");
        }
        return run(dir, env, selected, vars, tags, timeout, report);
    }

    private static String value(String[] args, int i, String opt) throws UsageException {
        if (i >= args.length || args[i].startsWith("--")) {
            throw new UsageException(opt + " 뒤에 값이 필요합니다.");
        }
        return args[i];
    }

    private static int intArg(String[] args, int i, String opt, int min, int max) throws UsageException {
        String v = value(args, i, opt);
        try {
            int n = Integer.parseInt(v);
            if (n < min || n > max) {
                throw new NumberFormatException();
            }
            return n;
        } catch (NumberFormatException e) {
            throw new UsageException(opt + " 값은 " + min + "~" + max + " 사이의 정수여야 합니다: " + v);
        }
    }

    // ---- serve ----

    private static int serve(Path dir, int port, String env, Duration timeout, boolean open) throws IOException {
        Environments envs = Environments.load(dir);
        envs.errors().forEach(e -> ERR.println("환경 파일 오류: " + e));
        envs.warnings().forEach(w -> ERR.println("경고: " + w));
        if (env != null && !envs.has(env)) {
            ERR.println("경고: 환경 '" + env + "'이(가) 환경 파일에 없습니다.");
        }
        WebServer server = new WebServer(dir, port, env, timeout);
        try {
            server.start();
        } catch (BindException e) {
            ERR.println("오류: 포트 " + port + "을(를) 쓸 수 없습니다. --port로 다른 포트를 지정하세요.");
            return 1;
        }
        OUT.println("http-deck: " + server.url());
        OUT.println("폴더: " + dir);
        OUT.println("끝내려면 Ctrl+C를 누르세요.");
        if (open) {
            openBrowser(server.url());
        }
        return -1;
    }

    private static void openBrowser(String url) {
        try {
            if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")) {
                new ProcessBuilder("open", url).inheritIO().start();
                return;
            }
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(URI.create(url));
                return;
            }
        } catch (Throwable ignored) {
            // fall through to the hint below
        }
        OUT.println("브라우저를 열지 못했습니다. 주소를 직접 여세요: " + url);
    }

    // ---- run ----

    private static int run(Path dir, String env, Profiles.Profile profile, Map<String, String> cliVars, List<String> tags,
                           Duration timeout, String report) throws Exception {
        Environments envs = Environments.load(dir);
        envs.errors().forEach(e -> ERR.println("환경 파일 오류: " + e));
        envs.warnings().forEach(w -> ERR.println("경고: " + w));
        if (!envs.has(env)) {
            throw new UsageException("환경 '" + env + "'이(가) 없습니다. 사용할 수 있는 환경: "
                    + (envs.names().isEmpty() ? "(없음; " + Environments.PUBLIC_FILE + " 필요)" : String.join(", ", envs.names())));
        }
        Masker masker = envs.masker();
        Workspace ws = Workspace.load(dir);
        List<RequestSpec> specs = profile == null ? List.copyOf(ws.requests()) : profile.select(ws);
        if (!tags.isEmpty()) {
            specs = specs.stream().filter(r -> r.tags().stream().anyMatch(tags::contains)).toList();
        }
        String tagText = "태그: " + String.join(", ", tags);
        String scope = profile == null ? tags.isEmpty() ? "전체" : tagText
                : "프로필: " + profile.name() + (tags.isEmpty() ? "" : " · " + tagText);
        if (specs.isEmpty()) {
            ERR.println("경고: 실행할 요청이 없습니다 (" + scope + ").");
            return 0;
        }
        Map<String, String> vars = profile == null ? cliVars : profile.varsWith(cliVars);
        RunStore store = new RunStore(ws.root());
        RunRecord rec = Runner.newRecord(env, scope, specs);
        rec.profile = profile == null ? null : profile.name();
        rec.overrideNames = List.copyOf(cliVars.keySet());
        store.save(rec);
        OUT.println("실행: " + scope + " · 환경 " + env + " · 요청 " + specs.size() + "개");
        int[] printed = {0};
        new Runner(ws, envs, env, vars, timeout).run(rec, specs, r -> {
            synchronized (r) {
                while (printed[0] < r.results.size() && !ResultEntry.PENDING.equals(r.results.get(printed[0]).status)) {
                    printResult(r.results.get(printed[0]++), masker);
                }
            }
            save(store, r);
        });
        Path file = store.save(rec);
        Map<String, Object> comparison = store.comparison(rec);
        @SuppressWarnings("unchecked")
        Map<String, Object> byRequest = (Map<String, Object>) comparison.get("byRequest");
        Map<String, Long> c = rec.counts();
        OUT.println();
        byRequest.forEach((id, kind) -> OUT.println(("newFail".equals(kind) ? "새 실패: " : "복구: ") + id));
        OUT.printf("통과 %d · 실패 %d · 오류 %d · 건너뜀 %d · %.1f초%n",
                c.get("pass"), c.get("fail"), c.get("error"), c.get("skipped"), rec.durationMs / 1000.0);
        OUT.println("실행 기록: " + file);
        if (report != null) {
            Path reportPath = Path.of(report).toAbsolutePath();
            if (reportPath.getParent() != null) {
                Files.createDirectories(reportPath.getParent());
            }
            Files.writeString(reportPath, ReportWriter.write(rec, comparison, masker), StandardCharsets.UTF_8);
            OUT.println("리포트: " + reportPath);
        }
        return c.get("fail") + c.get("error") > 0 ? 1 : 0;
    }

    private static void save(RunStore store, RunRecord rec) {
        try {
            store.save(rec);
        } catch (IOException e) {
            ERR.println("실행 기록을 저장하지 못했습니다: " + e.getMessage());
        }
    }

    private static void printResult(ResultEntry r, Masker masker) {
        String label = switch (r.status) {
            case "pass" -> "[통과]";
            case "fail" -> "[실패]";
            case "error" -> "[오류]";
            default -> "[건너뜀]";
        };
        StringBuilder line = new StringBuilder(label).append(' ').append(r.requestId).append("  ").append(r.name);
        if (r.response != null) {
            line.append("  ").append(r.response.status());
        }
        if (r.timeMs != null) {
            line.append("  ").append(r.timeMs).append("ms");
        }
        if (r.error != null) {
            line.append("  — ").append(r.error);
        }
        OUT.println(masker.mask(line.toString()));
        for (AssertionResult a : r.assertions) {
            if (!a.passed()) {
                OUT.println(masker.mask("    ✕ " + a.text() + "  기대값: " + a.expected() + "  실제값: " + a.actual()));
            }
        }
        for (String w : r.warnings) {
            OUT.println(masker.mask("    ! " + w));
        }
    }
}
