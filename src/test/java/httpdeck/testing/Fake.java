package httpdeck.testing;

import java.lang.reflect.Method;

/** examples/FakeApi.java(기본 패키지)를 리플렉션으로 띄웁니다. */
public final class Fake implements AutoCloseable {
    private final Object api;
    private final Class<?> c;

    private Fake(Object api, Class<?> c) {
        this.api = api;
        this.c = c;
    }

    public static Fake start() {
        try {
            Class<?> c = Class.forName("FakeApi");
            return new Fake(c.getMethod("start", int.class).invoke(null, 0), c);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    private Object call(String name, Class<?>[] types, Object... args) {
        try {
            Method m = c.getMethod(name, types);
            return m.invoke(api, args);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    public int port() { return (Integer) call("port", new Class<?>[0]); }

    public String base() { return "http://127.0.0.1:" + port(); }

    public void setBroken(boolean b) { call("setBroken", new Class<?>[] {boolean.class}, b); }

    public int logins() { return (Integer) call("logins", new Class<?>[0]); }

    public static String constant(String name) {
        try {
            return (String) Class.forName("FakeApi").getField(name).get(null);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public void close() { call("stop", new Class<?>[0]); }
}
