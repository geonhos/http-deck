package httpdeck.assertion;

/** Outcome of one expectation with its expected and actual values as display text. */
public record AssertionResult(String text, boolean implicit, boolean passed, String expected, String actual) {
}
