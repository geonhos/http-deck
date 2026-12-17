package httpdeck.parse;

/** A parse error located at {@code file:line} (1-based line, file relative to the root). */
public record ParseError(String file, int line, String message) {
    @Override
    public String toString() {
        return file + ":" + line + " " + message;
    }
}
