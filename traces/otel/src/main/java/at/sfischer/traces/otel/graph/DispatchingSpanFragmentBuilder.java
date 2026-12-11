package at.sfischer.traces.otel.graph;

import at.sfischer.constraints.data.model.CallEdge;
import at.sfischer.constraints.data.model.Graph;
import at.sfischer.traces.otel.clustering.ClusteredAbstractSpan;

import java.util.List;
import java.util.Optional;

public class DispatchingSpanFragmentBuilder implements SpanFragmentBuilder {

    private final List<MatchingSpanFragmentBuilder> builders;

    public DispatchingSpanFragmentBuilder(MatchingSpanFragmentBuilder... builders) {
        this.builders = List.of(builders);
    }

    @Override
    public GraphFragment buildFragment(ClusteredAbstractSpan span, Graph graph) {
        return findBuilder(span)
                .map(b -> b.buildFragment(span, graph))
                .orElse(null);
    }

    @Override
    public List<CallEdge> connectFragments(
            GraphFragment parent, ClusteredAbstractSpan parentSpan,
            GraphFragment child, ClusteredAbstractSpan childSpan,
            Graph graph
    ) {
        return findBuilder(childSpan)
                .map(b -> b.connectFragments(parent, parentSpan, child, childSpan, graph))
                .orElse(List.of());
    }

    @Override
    public List<CallEdge> timedEdges(GraphFragment parent, ClusteredAbstractSpan parentSpan,
                                     GraphFragment child, ClusteredAbstractSpan childSpan,
                                     List<CallEdge> connectingEdges) {
        return findBuilder(childSpan)
                .map(b -> b.timedEdges(parent, parentSpan, child, childSpan, connectingEdges))
                .orElse(List.of());
    }

    private Optional<MatchingSpanFragmentBuilder> findBuilder(ClusteredAbstractSpan span) {
        return builders.stream().filter(b -> b.match().matches(span).isMatch()).findFirst();
    }
}
