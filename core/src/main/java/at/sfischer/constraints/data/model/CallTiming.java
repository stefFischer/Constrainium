package at.sfischer.constraints.data.model;

/** A call's start delay from its caller's invocation start, and its own elapsed time. */
public record CallTiming(long delayFromCallerStartNanos, long durationNanos) {}
