package httpdeck.parse;

import httpdeck.json.JsonPath;

/** {@code # @capture var = $.path}. */
public record Capture(String var, JsonPath path) {
}
