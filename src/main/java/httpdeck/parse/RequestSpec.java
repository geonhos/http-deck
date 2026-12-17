package httpdeck.parse;

import httpdeck.assertion.Expectation;

import java.util.List;

/**
 * One request parsed from a {@code .http} file. Values still contain {@code {{variables}}}.
 *
 * @param id       {@code <relative path>#<1-based index>}
 * @param line     1-based line of the request line
 * @param body     body text, or null
 * @param bodyFile path after {@code <} relative to the .http file, or null
 * @param error    parse error or unsupported syntax; the request is not runnable when set
 * @param raw      the request's source text
 */
public record RequestSpec(String id, String file, int index, String name, int line,
                          String method, String url, String httpVersion, List<Header> headers,
                          String body, String bodyFile, List<String> tags, List<Expectation> expects,
                          List<Capture> captures, boolean noRedirect, List<String> warnings,
                          ParseError error, String raw) {
    public boolean runnable() {
        return error == null;
    }
}
