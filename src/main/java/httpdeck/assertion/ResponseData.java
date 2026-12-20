package httpdeck.assertion;

import java.util.List;
import java.util.Map;

/** A received response as seen by assertions and captures (full, unmasked body). */
public record ResponseData(int status, Map<String, List<String>> headers, String body, long timeMs) {
    /** Values of a header, matching the name case-insensitively; empty if absent. */
    public List<String> header(String name) {
        for (Map.Entry<String, List<String>> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(name)) {
                return e.getValue();
            }
        }
        return List.of();
    }
}
