package at.sfischer.traces.otel.graph;

import at.sfischer.traces.otel.clustering.ClusteredAbstractSpan;
import at.sfischer.traces.otel.matching.TraceNodeMatch;

public interface MatchingSpanFragmentBuilder extends SpanFragmentBuilder {
    TraceNodeMatch<ClusteredAbstractSpan> match();
}
