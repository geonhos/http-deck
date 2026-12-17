package httpdeck.store;

import httpdeck.parse.Header;

import java.util.List;

/** A stored (masked, possibly truncated) response. */
public record ReceivedResponse(int status, List<Header> headers, String body, boolean truncated) {
}
