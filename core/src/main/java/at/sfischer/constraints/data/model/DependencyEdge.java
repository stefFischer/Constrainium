package at.sfischer.constraints.data.model;

import at.sfischer.constraints.data.TypePromotionPolicy;

import java.util.List;

public class DependencyEdge extends Edge {

    public DependencyEdge(GraphNode from, GraphNode to) {
        super(from, to);
    }

    @Override
    protected Edge merge(GraphNode from, GraphNode to, List<Edge> originals, TypePromotionPolicy policy) {
        return new DependencyEdge(from, to);
    }
}
