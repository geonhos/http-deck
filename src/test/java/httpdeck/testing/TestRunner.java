package httpdeck.testing;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Small test runner: finds classes named *Test under the given class directory and runs every
 * public method annotated with {@link Test} on a fresh instance.
 */
public final class TestRunner {
    public static void main(String[] args) throws IOException {
        Path classes = Path.of(args.length > 0 ? args[0] : "build/test-classes");
        List<String> classNames = new ArrayList<>();
        try (Stream<Path> files = Files.walk(classes)) {
            files.filter(p -> p.getFileName().toString().endsWith("Test.class"))
                    .sorted(Comparator.comparing(Path::toString))
                    .forEach(p -> {
                        String rel = classes.relativize(p).toString().replace('\\', '/');
                        classNames.add(rel.substring(0, rel.length() - ".class".length()).replace('/', '.'));
                    });
        }
        int passed = 0;
        int failed = 0;
        List<String> failures = new ArrayList<>();
        for (String className : classNames) {
            Class<?> type;
            try {
                type = Class.forName(className);
            } catch (ClassNotFoundException e) {
                continue;
            }
            List<Method> methods = new ArrayList<>();
            for (Method m : type.getDeclaredMethods()) {
                if (m.isAnnotationPresent(Test.class)) {
                    methods.add(m);
                }
            }
            methods.sort(Comparator.comparing(Method::getName));
            for (Method m : methods) {
                String name = type.getSimpleName() + "." + m.getName();
                long start = System.nanoTime();
                try {
                    if (!Modifier.isPublic(m.getModifiers()) || m.getParameterCount() != 0) {
                        throw new AssertionError("@Test method must be public with no parameters");
                    }
                    Object instance = type.getDeclaredConstructor().newInstance();
                    m.invoke(instance);
                    passed++;
                    System.out.printf("PASS %s (%d ms)%n", name, (System.nanoTime() - start) / 1_000_000);
                } catch (Throwable t) {
                    Throwable cause = t instanceof InvocationTargetException ite && ite.getCause() != null ? ite.getCause() : t;
                    failed++;
                    failures.add(name);
                    System.out.printf("FAIL %s: %s%n", name, cause);
                    StackTraceElement[] trace = cause.getStackTrace();
                    for (int i = 0; i < Math.min(trace.length, 8); i++) {
                        System.out.println("    at " + trace[i]);
                    }
                }
            }
        }
        int total = passed + failed;
        System.out.println();
        if (total == 0) {
            System.out.println("No tests found in " + classes);
            System.exit(1);
        }
        if (!failures.isEmpty()) {
            System.out.println("Failed tests:");
            failures.forEach(f -> System.out.println("  " + f));
        }
        System.out.printf("Tests: %d, passed: %d, failed: %d%n", total, passed, failed);
        System.exit(failed == 0 ? 0 : 1);
    }
}
