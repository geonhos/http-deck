package httpdeck.testing;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** 작은 테스트 러너: *Test 클래스의 @Test 메서드를 실행합니다. 인자로 클래스 이름 일부를 주면 거릅니다. */
public final class TestRunner {
    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length > 0 ? args[0] : "out/test");
        List<String> filters = args.length > 1 ? Arrays.asList(args).subList(1, args.length) : List.of();
        List<String> classNames = new ArrayList<>();
        try (Stream<Path> s = Files.walk(root)) {
            s.filter(p -> p.toString().endsWith("Test.class"))
                    .forEach(p -> {
                        String rel = root.relativize(p).toString();
                        classNames.add(rel.substring(0, rel.length() - 6).replace('/', '.'));
                    });
        }
        classNames.sort(Comparator.naturalOrder());
        int passed = 0, failed = 0;
        List<String> failures = new ArrayList<>();
        for (String cn : classNames) {
            if (!filters.isEmpty() && filters.stream().noneMatch(cn::contains)) continue;
            Class<?> c = Class.forName(cn);
            if (Modifier.isAbstract(c.getModifiers())) continue;
            Method[] methods = c.getDeclaredMethods();
            Arrays.sort(methods, Comparator.comparing(Method::getName));
            for (Method m : methods) {
                if (!m.isAnnotationPresent(Test.class)) continue;
                String label = c.getSimpleName() + "." + m.getName();
                long t0 = System.nanoTime();
                try {
                    Object inst = c.getDeclaredConstructor().newInstance();
                    m.setAccessible(true);
                    m.invoke(inst);
                    passed++;
                    System.out.printf("PASS %s (%d ms)%n", label, (System.nanoTime() - t0) / 1_000_000);
                } catch (InvocationTargetException e) {
                    failed++;
                    Throwable cause = e.getCause();
                    System.out.println("FAIL " + label + ": " + cause);
                    failures.add(label);
                    StackTraceElement[] st = cause.getStackTrace();
                    for (int i = 0; i < Math.min(6, st.length); i++) System.out.println("       at " + st[i]);
                }
            }
        }
        System.out.println();
        System.out.printf("%d passed, %d failed%n", passed, failed);
        if (!failures.isEmpty()) {
            System.out.println("실패: " + String.join(", ", failures));
        }
        System.exit(failed == 0 && passed > 0 ? 0 : 1);
    }
}
