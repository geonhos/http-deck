package httpdeck.json;

/** Thrown when JSON text or a JSONPath expression cannot be parsed. */
public class JsonException extends RuntimeException {
    public JsonException(String message) {
        super(message);
    }
}
