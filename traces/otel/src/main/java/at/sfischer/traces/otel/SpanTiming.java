package at.sfischer.traces.otel;

import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;

/** Timestamps in the source unit, which may be unspecified for manually constructed spans. */
public record SpanTiming(long start, long end, TimeUnit unit) {

    /** Elapsed time in the source unit, if the interval is valid and fits in a long. */
    public OptionalLong duration() {
        long elapsed = end - start;
        if (end < start || elapsed < 0) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(elapsed);
    }
}
