package at.sfischer.constraints.data.model;

import at.sfischer.constraints.data.InOutputDataSchema;
import at.sfischer.constraints.data.SimpleDataSchema;
import at.sfischer.constraints.data.model.utils.GraphJsonExporter;
import at.sfischer.constraints.model.TypeEnum;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphTest {

    @Test
    void mergesFinalizedGraphsAndRebindsFlowsToUnifiedSchemas() {
        Graph cached = finalizedPattern("cached", "worker", true, new CallTiming(15, 20));
        Graph uncached = finalizedPattern("uncached", "worker", false, new CallTiming(90, 25));
        Graph merged = Graph.merge(List.of(cached, uncached), null);

        assertTrue(merged.isFinalized());
        assertEquals(Set.of("cached", "uncached"), merged.getTraceIds());
        assertEquals(3, merged.getNodes().size());
        assertEquals(1, merged.getEntryNodes().size());
        assertEquals(1, merged.getNode("service").getOutgoing().size());

        CallEdge entry = (CallEdge) merged.getNode("entry").getOutgoing().getFirst();
        CallEdge lookup = (CallEdge) merged.getNode("service").getOutgoing().getFirst();
        var mergedId = entry.getSchema().findDataSchemaEntry("input.payload.id");
        var cachedEntry = (CallEdge) cached.getNode("entry").getOutgoing().getFirst();
        var cachedId = cachedEntry.getSchema().findDataSchemaEntry("input.payload.id");
        assertNotSame(cachedId, mergedId);
        assertTrue(cachedId.mandatory);
        assertFalse(mergedId.mandatory);
        assertEquals(TypeEnum.INTEGER, cachedId.type);
        assertEquals(TypeEnum.NUMBER, mergedId.type);
        assertFalse(entry.getSchema().findDataSchemaEntry("input.payload.coupon").mandatory);
        assertTrue(entry.getSchema().findDataSchemaEntry("output.payload.id").mandatory);

        assertEquals(Map.of("cached", List.of(new CallTiming(15, 20)), "uncached", List.of(new CallTiming(90, 25))),
                lookup.getTimingsByTraceId());
        assertEquals(2, entry.getDataFlowsTo(lookup).size());
        for (DataFlow flow : entry.getDataFlowsTo(lookup)) {
            assertSame(lookup.getSchema().findDataSchemaEntry("input.payload.id"), flow.getDataFlows().get(mergedId));
        }
        assertEquals(2, merged.deriveDataPaths("input.payload.id").getRoots().size());
        GraphJsonExporter.export(merged);
    }

    @Test
    void remapsCollidingRowsWithoutJoiningUnrelatedPaths() {
        Graph first = finalizedPattern("same-pattern", "cache", true, new CallTiming(15, 20));
        Graph second = finalizedPattern("same-pattern", "database", true, new CallTiming(90, 25));

        Graph merged = Graph.merge(List.of(first, second), null);

        var roots = merged.deriveDataPaths("input.payload.id").getRoots();
        assertEquals(2, roots.size());
        for (DataPathNode root : roots) {
            assertEquals(1, root.getNext().size());
        }
        assertEquals(Set.of("cache", "database"),
                Set.of(roots.getFirst().getNext().getFirst().getEdge().getTo().getId(),
                        roots.getLast().getNext().getFirst().getEdge().getTo().getId()));
    }

    private Graph finalizedPattern(String traceId, String destination, boolean cached, CallTiming timing) {
        Graph graph = new Graph();
        GraphNode start = graph.getOrCreateNode(new GraphNode("entry", "entry"));
        GraphNode service = graph.getOrCreateNode(new GraphNode("service", "service"));
        GraphNode target = graph.getOrCreateNode(new GraphNode(destination, destination));
        graph.addEntryNode(start);

        SimpleDataSchema input = new SimpleDataSchema();
        var payload = input.objectEntry("payload", true).dataSchema;
        if (cached) {
            payload.integerEntry("id", true);
        } else {
            payload.numberEntry("id", false);
            payload.stringEntry("coupon", true);
        }
        SimpleDataSchema output = new SimpleDataSchema();
        output.objectEntry("payload", true).dataSchema.integerEntry("id", true);
        CallEdge entry = new SynchronousCallEdge(start, service, new InOutputDataSchema<>(input, output));
        CallEdge lookup = new DatabaseQueryEdge(service, target,
                new InOutputDataSchema<>(input.clone(), new SimpleDataSchema()), "lookup");
        lookup.addTiming(traceId, timing);
        DataFlow flow = new DataFlow(traceId, entry, lookup, 0, 0);
        flow.addMapping(entry.getSchema().findDataSchemaEntry("input.payload.id"),
                lookup.getSchema().findDataSchemaEntry("input.payload.id"));
        entry.addDataFlow(flow);
        graph.finalizeGraph();
        return graph;
    }

    @Test
    void legacyNodesKeepUnknownTypeAndStillMergeById() {
        Graph graph = new Graph();
        GraphNode original = graph.getOrCreateNode(new GraphNode("node", "original"));
        GraphNode duplicate = new GraphNode("node", "another name");

        graph.addEntryNode(duplicate);

        assertEquals("unknown", original.getType());
        assertSame(original, graph.getOrCreateNode(duplicate));
        assertSame(original, graph.getEntryNodes().iterator().next());
        assertEquals(1, graph.getNodes().size());
    }

    @Test
    void nodesWithTheSameIdAndTypeKeepTheOriginalInstanceAndEdges() {
        Graph graph = new Graph();
        GraphNode original = graph.getOrCreateNode(new GraphNode("service", "Service", "custom-service"));
        GraphNode endpoint = graph.getOrCreateNode(new GraphNode("endpoint", "Endpoint", "endpoint"));
        Edge edge = new DependencyEdge(original, endpoint);

        GraphNode merged = graph.getOrCreateNode(new GraphNode("service", "Renamed", "custom-service"));

        assertSame(original, merged);
        assertEquals("custom-service", merged.getType());
        assertSame(edge, merged.getOutgoing().getFirst());
        assertSame(original, edge.getFrom());
    }

    @ParameterizedTest
    @ValueSource(strings = {"database", "unknown"})
    void rejectsConflictingTypesWithoutReplacingTheRegisteredNode(String conflictingType) {
        Graph graph = new Graph();
        GraphNode original = graph.getOrCreateNode(new GraphNode("shared", "Service", "service"));

        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class, () ->
                graph.addEntryNode(new GraphNode("shared", "Other", conflictingType)));

        assertTrue(exception.getMessage().contains("shared"));
        assertTrue(exception.getMessage().contains(conflictingType));
        assertSame(original, graph.getNode("shared"));
        assertTrue(graph.getEntryNodes().isEmpty());
        assertEquals(1, graph.getNodes().size());
    }
}
