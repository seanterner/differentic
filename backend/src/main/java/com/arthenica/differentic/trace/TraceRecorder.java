package com.arthenica.differentic.trace;

/**
 * Appends trace events. Implementations fail open: I/O and serialization failures are logged and
 * counted, never thrown to the caller. A payload bound to the wrong key kind is a programming error
 * and throws {@link IllegalArgumentException}.
 */
public interface TraceRecorder {

    void append(TraceEventType type, TraceKey key, TracePayload payload);
}
