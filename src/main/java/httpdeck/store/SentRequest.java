package httpdeck.store;

import httpdeck.parse.Header;

import java.util.List;

/** The substituted (and masked) request that was sent or would have been sent. */
public record SentRequest(String method, String url, List<Header> headers, String body) {
}
