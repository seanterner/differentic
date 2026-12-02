package com.arthenica.differentic.compare;

import java.util.List;

/**
 * One or both comparison inputs are not available to the requesting session. Unknown, expired,
 * evicted, and other-session file IDs are deliberately indistinguishable. No comparison was started.
 */
public final class InputsUnavailableException extends RuntimeException {

    private final List<ComparisonInput> unavailable;

    public InputsUnavailableException(List<ComparisonInput> unavailable) {
        super("A comparison input is no longer available; upload it again");
        if (unavailable.isEmpty()) {
            throw new IllegalArgumentException("At least one input must be unavailable");
        }
        this.unavailable = List.copyOf(unavailable);
    }

    /** The unavailable inputs in request order (original before revised). */
    public List<ComparisonInput> unavailable() {
        return unavailable;
    }
}
