package httpdeck.parse;

import java.util.List;
import java.util.Map;

/** A parsed {@code .http} file: its file variables, requests and parse errors. */
public record HttpFile(String path, Map<String, String> vars, List<RequestSpec> requests, List<ParseError> errors) {
    public String name() {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }
}
