package httpdeck.testing;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * A small test runner. Runs every public no-arg method whose name starts with "test" in the listed classes.
 * A class may define static {@code beforeAll()} / {@code afterAll()}. Exit code 1 if any test fails.
 * Pass a substring as the first argument to run only matching tests.
 */
public final class TestRunner {
    private static final String[] CLASSES = {
            "httpdeck.tests.JsonTest",
            "httpdeck.tests.ParserTest",
            "httpdeck.tests.ResolverTest",
            "httpdeck.tests.AsserterTest",
            "httpdeck.tests.MaskingTest",
            "httpdeck.tests.WorkspaceTest",
            "httpdeck.tests.RunnerIT",
            "httpdeck.tests.RunCommandIT",
            "httpdeck.tests.ServeApiIT",
    };

    public static void main(String[] args) throws Exception {
        String filter = args.length > 0 ? args[0] : null;
        int passed = 0;
        List<String> failures = new ArrayList<>();
        long start = System.nanoTime();
        for (String cn : CLASSES) {
            Class<?> c = Class.forName(cn);
            List<Method> tests = new ArrayList<>();
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().startsWith("test") && m.getParameterCount() == 0 && Modifier.isPublic(m.getModifiers())) {
                    if (filter == null || (cn + "." + m.getName()).contains(filter)) {
                        tests.add(m);
                    }
                }
            }
            if (tests.isEmpty()) {
                continue;
            }
            tests.sort(Comparator.comparing(Method::getName));
            System.out.println("▶ " + c.getSimpleName());
            if (!callStatic(c, "beforeAll", failures)) {
                continue;
            }
            Object instance = c.getDeclaredConstructor().newInstance();
            for (Method m : tests) {
                long t0 = System.nanoTime();
                try {
                    m.invoke(Modifier.isStatic(m.getModifiers()) ? null : instance);
                    passed++;
                    System.out.printf("  ✓ %s (%dms)%n", m.getName(), (System.nanoTime() - t0) / 1_000_000);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    failures.add(c.getSimpleName() + "." + m.getName() + ": " + cause);
                    System.out.printf("  ✕ %s: %s%n", m.getName(), cause);
                    StackTraceElement[] st = cause.getStackTrace();
                    Arrays.stream(st).filter(s -> s.getClassName().startsWith("httpdeck.tests")).limit(3)
                            .forEach(s -> System.out.println("      at " + s));
                }
            }
            callStatic(c, "afterAll", failures);
        }
        System.out.println();
        System.out.printf("테스트 %d개 중 %d개 통과, %d개 실패 (%.1f초)%n", passed + failures.size(), passed,
                failures.size(), (System.nanoTime() - start) / 1e9);
        for (String f : failures) {
            System.out.println("  실패: " + f);
        }
        System.exit(failures.isEmpty() ? 0 : 1);
    }

    private static boolean callStatic(Class<?> c, String name, List<String> failures) {
        try {
            Method m = c.getDeclaredMethod(name);
            m.invoke(null);
            return true;
        } catch (NoSuchMethodException e) {
            return true;
        } catch (InvocationTargetException e) {
            failures.add(c.getSimpleName() + "." + name + ": " + e.getCause());
            System.out.println("  ✕ " + name + ": " + e.getCause());
            e.getCause().printStackTrace(System.out);
            return false;
        } catch (IllegalAccessException e) {
            failures.add(c.getSimpleName() + "." + name + ": " + e);
            return false;
        }
    }
}
