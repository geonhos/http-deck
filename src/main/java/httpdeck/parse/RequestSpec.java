package httpdeck.parse;

import httpdeck.assertion.Expectation;
import httpdeck.json.Json;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One request parsed from a {@code .http} file. */
public final class RequestSpec {
    public record Header(String name, String value) {}

    public record Capture(String var, String path) {}

    public record Problem(String file, int line, String message) {
        public Map<String, Object> toJson() {
            return Json.obj("file", file, "line", line, "message", message);
        }

        public String where() {
            return file + ":" + line;
        }
    }

    /** {@code <relative path>#<index>}. */
    public String id;
    public String file;
    public Path baseDir;
    public int index;
    public int line;
    public String name;
    public final List<String> tags = new ArrayList<>();
    public final List<Expectation> expects = new ArrayList<>();
    public final List<String> expectSources = new ArrayList<>();
    public final List<Capture> captures = new ArrayList<>();
    public boolean noRedirect;
    public String method;
    public String url;
    public final List<Header> headers = new ArrayList<>();
    public String body = "";
    public String raw;
    public final List<String> warnings = new ArrayList<>();
    public final List<Problem> errors = new ArrayList<>();
    /** Reason the request uses syntax that http-deck does not run, or null. */
    public String unsupported;
    /** Variables of the file this request belongs to. */
    public Map<String, String> fileVars = Map.of();

    public boolean runnable() {
        return errors.isEmpty() && unsupported == null;
    }

    public Map<String, Object> summaryJson() {
        List<Object> errs = new ArrayList<>();
        for (Problem p : errors) {
            errs.add(p.toJson());
        }
        return Json.obj(
                "type", "request",
                "id", id,
                "name", name,
                "file", file,
                "index", index,
                "line", line,
                "method", method,
                "url", url,
                "tags", tags,
                "errors", errs,
                "warnings", warnings,
                "unsupported", unsupported);
    }
}
