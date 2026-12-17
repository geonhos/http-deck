package httpdeck.testing;

import java.util.Objects;

/** Assertions for the test runner. */
public final class Check {
    private Check() {}

    public static void eq(Object expected, Object actual) {
        eq(expected, actual, "");
    }

    public static void eq(Object expected, Object actual, String msg) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError((msg.isEmpty() ? "" : msg + ": ") + "기대 <" + expected + "> 실제 <" + actual + ">");
        }
    }

    public static void isTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError(msg);
        }
    }

    public static void contains(String haystack, String needle) {
        if (haystack == null || !haystack.contains(needle)) {
            throw new AssertionError("<" + needle + "> 를 포함해야 합니다: " + abbreviate(haystack));
        }
    }

    public static void notContains(String haystack, String needle) {
        if (haystack != null && haystack.contains(needle)) {
            throw new AssertionError("<" + needle + "> 를 포함하면 안 됩니다: " + abbreviate(haystack));
        }
    }

    public static <T extends Throwable> T throwsA(Class<T> type, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) {
                return type.cast(t);
            }
            throw new AssertionError("예외 " + type.getSimpleName() + " 대신 " + t + " 발생");
        }
        throw new AssertionError("예외 " + type.getSimpleName() + "가 발생해야 합니다");
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "null";
        }
        return s.length() > 400 ? s.substring(0, 400) + "…" : s;
    }
}
