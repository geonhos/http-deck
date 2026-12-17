package httpdeck.store;

import httpdeck.assertion.AssertionResult;

import java.util.ArrayList;
import java.util.List;

/** Result of one request in a run. Mutated only while holding the owning {@link RunRecord}'s lock. */
public final class ResultEntry {
    public static final String PENDING = "pending";

    public int index;
    public String requestId;
    public String name;
    public String file;
    public int line;
    public String status = PENDING;
    public SentRequest request;
    public ReceivedResponse response;
    public Long timeMs;
    public List<AssertionResult> assertions = new ArrayList<>();
    public String error;
    public List<String> warnings = new ArrayList<>();
    public String note = "";
}
