package at.sfischer.constraints.data.model;

import at.sfischer.constraints.data.DataSchemaEntry;
import at.sfischer.constraints.data.SimpleDataSchema;
import at.sfischer.constraints.data.TypePromotionPolicy;
import at.sfischer.constraints.miner.ConstraintPolicy;
import at.sfischer.constraints.miner.NoViolationsPolicy;
import at.sfischer.constraints.model.Node;

import java.util.*;

public class Graph {

    private final Set<GraphNode> entryNodes = new HashSet<>();

    private final Map<String, GraphNode> nodes = new HashMap<>();
    private final Set<CallRelation> callRelations = new LinkedHashSet<>();
    private final Set<Set<CallRelation>> callRelationGroups = new LinkedHashSet<>();
    private final Set<String> traceIds = new LinkedHashSet<>();
    private boolean finalized;

    /** Combines finalized graphs while retaining each pattern's data flows and timing samples. */
    public static Graph merge(Collection<Graph> graphs, TypePromotionPolicy policy) {
        Graph merged = new Graph();
        Map<EdgeKey, List<Edge>> groups = new LinkedHashMap<>();
        for (Graph graph : new LinkedHashSet<>(graphs)) {
            if (!graph.isFinalized()) {
                throw new IllegalArgumentException("Only finalized graphs can be merged.");
            }
            for (GraphNode node : graph.getNodes()) {
                merged.getOrCreateNode(new GraphNode(node.getId(), node.getName(), node.getType()));
            }
            for (GraphNode entry : graph.getEntryNodes()) {
                merged.addEntryNode(merged.getNode(entry.getId()));
            }
            merged.traceIds.addAll(graph.getTraceIds());
            for (Edge edge : graph.edges()) {
                graph.validateEdge(edge);
                groups.computeIfAbsent(EdgeKey.of(edge), ignored -> new ArrayList<>()).add(edge);
            }
        }

        Map<Edge, Edge> destinations = new IdentityHashMap<>();
        List<DataFlow> flows = new ArrayList<>();
        for (List<Edge> originals : groups.values()) {
            Edge first = originals.getFirst();
            Edge edge = first.merge(merged.getNode(first.getFrom().getId()),
                    merged.getNode(first.getTo().getId()), originals, policy);
            if (edge.getClass() != first.getClass()) {
                throw new IllegalArgumentException("Edge merge did not preserve type " + first.getClass().getName());
            }
            for (Edge original : originals) {
                destinations.put(original, edge);
                if (original instanceof CallEdge call && edge instanceof CallEdge combined) {
                    call.getTimingsByTraceId().forEach((traceId, timings) ->
                            timings.forEach(timing -> combined.addTiming(traceId, timing)));
                    flows.addAll(call.getDataFlows());
                }
            }
        }

        copyFlows(flows, destinations);
        merged.finalizeGraph();
        return merged;
    }

    private static void copyFlows(List<DataFlow> flows, Map<Edge, Edge> destinations) {
        Map<EdgeTrace, Map<Integer, Integer>> rows = remapRows(flows, destinations);
        Map<CallEdge, Map<String, DataSchemaEntry<SimpleDataSchema>>> fields = new IdentityHashMap<>();
        for (DataFlow flow : flows) {
            String traceId = flow.getTraceId();
            CallEdge from = mergedCall(flow.getFrom(), destinations);
            CallEdge to = mergedCall(flow.getTo(), destinations);
            var sourceFields = fields.computeIfAbsent(from, CallEdge::fieldsByQualifiedName);
            var targetFields = fields.computeIfAbsent(to, CallEdge::fieldsByQualifiedName);
            DataFlow copy = new DataFlow(traceId, from, to,
                    remappedRow(rows, flow.getFrom(), traceId, flow.getSourceRow()),
                    remappedRow(rows, flow.getTo(), traceId, flow.getTargetRow()));
            flow.getDataFlows().forEach((source, target) ->
                    copy.addMapping(resolveField(sourceFields, source), resolveField(targetFields, target)));
            from.addDataFlow(copy);
        }
    }

    private static DataSchemaEntry<SimpleDataSchema> resolveField(
            Map<String, DataSchemaEntry<SimpleDataSchema>> fields, DataSchemaEntry<SimpleDataSchema> original) {
        var merged = fields.get(original.getQualifiedName());
        if (merged == null) {
            throw new IllegalArgumentException("Cannot resolve merged data-flow field: " + original.getQualifiedName());
        }
        return merged;
    }

    private static CallEdge mergedCall(CallEdge edge, Map<Edge, Edge> destinations) {
        if (destinations.get(edge) instanceof CallEdge merged) {
            return merged;
        }
        throw new IllegalArgumentException("Data flow references an edge outside the graphs being merged.");
    }

    private static Map<EdgeTrace, Map<Integer, Integer>> remapRows(List<DataFlow> flows, Map<Edge, Edge> destinations) {
        Map<EdgeTrace, Set<Integer>> observed = new LinkedHashMap<>();
        for (DataFlow flow : flows) {
            observed.computeIfAbsent(new EdgeTrace(flow.getFrom(), flow.getTraceId()), ignored -> new LinkedHashSet<>())
                    .add(flow.getSourceRow());
            observed.computeIfAbsent(new EdgeTrace(flow.getTo(), flow.getTraceId()), ignored -> new LinkedHashSet<>())
                    .add(flow.getTargetRow());
        }

        Map<EdgeTrace, List<EdgeTrace>> groups = new HashMap<>();
        for (EdgeTrace original : observed.keySet()) {
            EdgeTrace merged = new EdgeTrace(mergedCall(original.edge(), destinations), original.traceId());
            groups.computeIfAbsent(merged, ignored -> new ArrayList<>()).add(original);
        }

        Map<EdgeTrace, Map<Integer, Integer>> remapped = new HashMap<>();
        for (List<EdgeTrace> originals : groups.values()) {
            if (originals.size() == 1) {
                EdgeTrace original = originals.getFirst();
                Set<Integer> originalRows = observed.get(original);
                if (originalRows.contains(null)) {
                    int row = 0;
                    while (originalRows.contains(row)) {
                        row++;
                    }
                    Map<Integer, Integer> legacy = new HashMap<>();
                    legacy.put(null, row);
                    remapped.put(original, legacy);
                }
                continue;
            }

            int row = 0;
            for (EdgeTrace original : originals) {
                Map<Integer, Integer> assigned = new HashMap<>();
                for (Integer oldRow : observed.get(original)) {
                    assigned.put(oldRow, row++);
                }
                remapped.put(original, assigned);
            }
        }
        return remapped;
    }

    private static Integer remappedRow(Map<EdgeTrace, Map<Integer, Integer>> rows,
                                       CallEdge edge, String traceId, Integer row) {
        Map<Integer, Integer> remapped = rows.get(new EdgeTrace(edge, traceId));
        return remapped == null ? row : remapped.getOrDefault(row, row);
    }

    private record EdgeTrace(CallEdge edge, String traceId) {}

    private record EdgeKey(String from, String to, Class<? extends Edge> kind, Object operation) {
        static EdgeKey of(Edge edge) {
            return new EdgeKey(edge.getFrom().getId(), edge.getTo().getId(), edge.getClass(), edge.mergeIdentity());
        }
    }

    public GraphNode getOrCreateNode(GraphNode candidate) {
        checkMutable();
        GraphNode node = nodes.computeIfAbsent(
                candidate.getId(),
                id -> {
                    candidate.attachTo(this);
                    return candidate;
                }
        );
        if (!node.getType().equals(candidate.getType())) {
            throw new IllegalArgumentException("Conflicting types for graph node '" + candidate.getId()
                    + "': '" + node.getType() + "' and '" + candidate.getType() + "'");
        }

        return node;
    }

    public Collection<GraphNode> getNodes() {
        return Collections.unmodifiableCollection(nodes.values());
    }

    public GraphNode getNode(String id){
        return this.nodes.get(id);
    }

    public void addEntryNode(GraphNode candidate){
        GraphNode node = getOrCreateNode(candidate);
        this.entryNodes.add(node);
    }

    public Set<GraphNode> getEntryNodes() {
        return Collections.unmodifiableSet(entryNodes);
    }

    public boolean isFinalized() {
        return finalized;
    }

    private void checkMutable() {
        if (finalized) {
            throw new IllegalStateException("The graph is finalized.");
        }
    }

    public Set<CallRelation> getCallRelations() {
        return Collections.unmodifiableSet(callRelations);
    }

    public Set<String> getTraceIds() {
        Set<String> ids = new LinkedHashSet<>(traceIds);
        for (Edge edge : edges()) {
            if (edge instanceof CallEdge call) {
                ids.addAll(call.getTraceIds());
                for (DataFlow flow : call.getDataFlows()) {
                    ids.add(flow.getTraceId());
                }
            }
        }

        return Collections.unmodifiableSet(ids);
    }

    /** Without an explicit group, relations with the same trace and edge pair are compared together. */
    public void addCallRelation(CallRelation relation) {
        checkMutable();
        validateRelation(relation);
        callRelations.add(relation);
    }

    /** Records comparable observations of one logical call relationship, possibly across executions. */
    public void addCallRelationGroup(Collection<CallRelation> relations) {
        checkMutable();
        Set<CallRelation> group = new LinkedHashSet<>(relations);
        if (group.isEmpty()) {
            return;
        }

        CallRelation first = group.iterator().next();
        for (CallRelation relation : group) {
            validateRelation(relation);
            if (relation.source() != first.source() || relation.target() != first.target()) {
                throw new IllegalArgumentException("Comparable observations must refer to the same pair of edges.");
            }
        }

        callRelationGroups.add(Collections.unmodifiableSet(group));
        callRelations.addAll(group);
    }

    /** Immutable snapshots preserve grouping for inspection or later graph composition. */
    public List<List<CallRelation>> getCallRelationGroups() {
        List<List<CallRelation>> groups = new ArrayList<>();
        Set<CallRelation> explicitlyGrouped = new HashSet<>();
        for (Set<CallRelation> group : callRelationGroups) {
            groups.add(List.copyOf(group));
            explicitlyGrouped.addAll(group);
        }

        Map<DefaultGroup, List<CallRelation>> defaults = new LinkedHashMap<>();
        for (CallRelation relation : callRelations) {
            if (!explicitlyGrouped.contains(relation)) {
                DefaultGroup key = new DefaultGroup(relation.traceId(), relation.source(), relation.target());
                defaults.computeIfAbsent(key, ignored -> new ArrayList<>()).add(relation);
            }
        }

        for (List<CallRelation> group : defaults.values()) {
            groups.add(List.copyOf(group));
        }

        return List.copyOf(groups);
    }

    private void validateRelation(CallRelation relation) {
        validateEdge(relation.source());
        validateEdge(relation.target());
        relation.source().dataRow(relation.traceId(), relation.sourceRow());
        relation.target().dataRow(relation.traceId(), relation.targetRow());
    }

    private record DefaultGroup(String traceId, CallEdge source, CallEdge target) {}

    public void finalizeGraph() {
        finalizeGraph(null);
    }

    /** Derives results once, releases raw evidence, and prevents further graph mutations. */
    public void finalizeGraph(TypePromotionPolicy policy) {
        finalizeGraph(policy, List.of());
    }

    /** Additional Boolean term templates supplement the defaults for every data-flow comparison. */
    public void finalizeGraph(TypePromotionPolicy policy, Collection<? extends Node> additionalTerms) {
        finalizeGraph(policy, additionalTerms, new NoViolationsPolicy());
    }

    /** Applies the supplied retention policy to every comparable group before discarding the data. */
    public void finalizeGraph(TypePromotionPolicy policy, Collection<? extends Node> additionalTerms, ConstraintPolicy retentionPolicy) {
        if (finalized) {
            return;
        }

        List<Node> matchingTerms = List.copyOf(additionalTerms);
        Objects.requireNonNull(retentionPolicy, "retentionPolicy");
        List<Edge> allEdges = edges();
        for (Edge edge : allEdges) {
            validateEdge(edge);
        }

        Set<String> ids = getTraceIds();
        List<CallEdge> calls = allEdges.stream().filter(CallEdge.class::isInstance).map(CallEdge.class::cast).toList();
        boolean hasSamples = calls.stream().anyMatch(CallEdge::hasData);
        if (hasSamples) {
            calls.forEach(CallEdge::clearDataFlows);
        }
        for (CallEdge edge : calls) {
            edge.deriveSchema(policy);
        }

        inferDataFlows(policy, matchingTerms, retentionPolicy);
        for (Edge edge : allEdges) {
            edge.freeze();
        }
        nodes.values().forEach(GraphNode::freeze);
        calls.forEach(CallEdge::discardData);
        callRelations.clear();
        callRelationGroups.clear();
        traceIds.addAll(ids);
        finalized = true;
    }

    private void inferDataFlows(TypePromotionPolicy policy, Collection<? extends Node> additionalTerms, ConstraintPolicy retentionPolicy) {
        for (List<CallRelation> group : getCallRelationGroups()) {
            group.getFirst().source().inferDataFlows(group, policy, additionalTerms, retentionPolicy);
        }
    }

    private List<Edge> edges() {
        Set<Edge> result = new LinkedHashSet<>();
        for (GraphNode node : nodes.values()) {
            result.addAll(node.getOutgoing());
            result.addAll(node.getIncoming());
        }
        return List.copyOf(result);
    }

    private void validateEdge(Edge edge) {
        if (nodes.get(edge.getFrom().getId()) != edge.getFrom() || nodes.get(edge.getTo().getId()) != edge.getTo()) {
            throw new IllegalArgumentException("Edge endpoints must be registered in this graph: " + edge);
        }
    }

    public DataPaths deriveDataPaths(String qualifiedName) {
        List<DataPathNode> roots = new ArrayList<>();
        for (GraphNode entryNode : entryNodes) {
            for (Edge edge : entryNode.getOutgoing()) {
                if (!(edge instanceof CallEdge callEdge)) {
                    continue;
                }

                DataSchemaEntry<SimpleDataSchema> entry = callEdge.getSchema().findDataSchemaEntry(qualifiedName);
                if (entry == null) {
                    continue;
                }

                roots.addAll(entryNode.deriveDataPaths(entry).getRoots());
            }
        }

        return new DataPaths(roots);
    }
}
