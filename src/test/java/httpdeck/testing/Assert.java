package httpdeck.testing;

import java.util.Objects;

public final class Assert {
    private Assert() {}

    public static void eq(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void eq(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + ": expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void isTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void isFalse(boolean cond, String msg) {
        if (cond) throw new AssertionError(msg);
    }

    public static void contains(String haystack, String needle) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError("expected to contain <" + needle + "> in <" + abbreviate(haystack) + ">");
        }
    }

    public static void notContains(String haystack, String needle) {
        if (haystack != null && haystack.contains(needle)) {
            throw new AssertionError("expected NOT to contain <" + needle + "> in <" + abbreviate(haystack) + ">");
        }
    }

    public interface ThrowingRunnable { void run() throws Exception; }

    public static Throwable throwsAny(ThrowingRunnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            return t;
        }
        throw new AssertionError("expected an exception");
    }

    private static String abbreviate(String s) {
        if (s == null) return "null";
        return s.length() > 600 ? s.substring(0, 600) + "…" : s;
    }
}
