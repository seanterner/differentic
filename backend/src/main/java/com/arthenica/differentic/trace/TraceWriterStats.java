package com.arthenica.differentic.trace;

/** Counters for one writer run. {@code lastSeq} counts every assigned sequence number. */
public record TraceWriterStats(long appended, long failed, long lastSeq) {}
