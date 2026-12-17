package httpdeck.assertion;

import java.util.LinkedHashMap;
import java.util.Map;

/** 검증 하나의 결과. 기대값과 실제값을 함께 기록합니다. */
public record AssertionResult(String expr, String expected, String actual, boolean pass, boolean implicit) {
    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("expr", expr);
        m.put("expected", expected);
        m.put("actual", actual);
        m.put("pass", pass);
        m.put("implicit", implicit);
        return m;
    }
}
