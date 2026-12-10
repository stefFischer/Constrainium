package at.scch.traceon.otel.graph;

import at.sfischer.constraints.data.DataObject;
import at.sfischer.constraints.data.DataSchemaEntry;
import at.sfischer.constraints.data.SimpleDataSchema;
import at.sfischer.constraints.data.model.AsynchronousCallEdge;
import at.sfischer.constraints.data.model.CallTiming;
import at.sfischer.constraints.data.model.Graph;
import at.sfischer.constraints.data.model.DataFlow;
import at.sfischer.constraints.data.model.Edge;
import at.sfischer.constraints.data.model.GraphNode;
import at.sfischer.traces.otel.Span;
import at.sfischer.traces.otel.abstraction.AbstractSpan;
import at.sfischer.traces.otel.abstraction.SpanAbstractor;
import at.sfischer.traces.otel.abstraction.TraceAbstractor;
import at.sfischer.traces.otel.clustering.ClusteredAbstractSpan;
import at.sfischer.traces.otel.dataextraction.SpanData;
import at.sfischer.traces.otel.graph.CallGraphBuilder;
import at.sfischer.traces.otel.graph.DispatchingSpanFragmentBuilder;
import at.sfischer.traces.otel.matching.SpanMatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KafkaSpanFragmentBuilderTest {

    @Test
    void recordsConsumerTimingOnTheTopicToServiceEdge() {
        Span parent = new Span("kafka.consume", "parent", "trace", null, "consumer", null,
                1_000_000, 1_351_766, TimeUnit.MICROSECONDS);
        parent.getAttributes().put("service.name", "order-service");
        parent.getAttributes().put("messaging.destination.name", "checkout.orders");
        Span child = new Span("order.created process", "child", "trace", "parent", "consumer", null,
                1_106_393, 1_106_464, TimeUnit.MICROSECONDS);
        child.getAttributes().put("service.name", "invoice-service");
        child.getAttributes().put("messaging.destination.name", "order.created");
        parent.addChild(child);

        TraceAbstractor abstractor = new TraceAbstractor(new SpanAbstractor(SpanMatch.kind("consumer")) {
            @Override
            public AbstractSpan abstractSpan(Span span) {
                AbstractSpan result = new AbstractSpan(span.getName(), span.getKind());
                transferAttributes(span, result, "service.name", "messaging.destination.name");
                result.getAttributes().put("messaging.system", "kafka");
                return result;
            }
        });
        CallGraphBuilder builder = new CallGraphBuilder(
                new DispatchingSpanFragmentBuilder(new TraceonSpanFragmentBuilders.Kafka()));
        Graph graph = builder.build(new ClusteredAbstractSpan(abstractor.abstractTrace(parent)));
        String traceId = graph.getTraceIds().iterator().next();

        assertEquals(Map.of(traceId, List.of(new CallTiming(106_393_000, 71_000))),
                findEdge(graph, "order.created", "invoice-service").getTimingsByTraceId());
        assertTrue(findEdge(graph, "order-service", "order.created").getTimingsByTraceId().isEmpty());
    }

    @Test
    void infersMessageFieldsAcrossTheTopicIntoALeafConsumer() {
        ClusteredAbstractSpan parentSpan = createSpan(
                "consumer", "order-service", "checkout.orders", "{checkoutId:'checkout-1'}"
        );
        ClusteredAbstractSpan childSpan = createSpan(
                "consumer", "invoice-service", "order.created", "{orderId:'order-1'}"
        );
        parentSpan.addChild(childSpan);

        CallGraphBuilder builder = new CallGraphBuilder(
                new DispatchingSpanFragmentBuilder(new TraceonSpanFragmentBuilders.Kafka())
        );
        Graph graph = builder.build(parentSpan, new TraceonTypePromotionPolicy());
        AsynchronousCallEdge publication = findEdge(graph, "order-service", "order.created");
        AsynchronousCallEdge consumption = findEdge(graph, "order.created", "invoice-service");

        List<DataFlow> flows = publication.getDataFlowsTo(consumption);
        assertEquals(1, flows.size());

        DataSchemaEntry<SimpleDataSchema> publishedOrderId = publication.getSchema().findDataSchemaEntry("orderId");
        DataSchemaEntry<SimpleDataSchema> consumedOrderId = consumption.getSchema().findDataSchemaEntry("orderId");
        assertNotNull(publishedOrderId);
        assertNotNull(consumedOrderId);
        assertSame(consumedOrderId, flows.getFirst().getDataFlows().get(publishedOrderId));
    }

    @Test
    void doesNotInferAnInternalEdgeIntoItselfWhenTopicIsAlreadyShared() {
        ClusteredAbstractSpan producer = createSpan(
                "producer", "checkout-service", "checkout.orders", "{cartId:'cart-1'}"
        );
        ClusteredAbstractSpan consumer = createSpan(
                "consumer", "order-service", "checkout.orders", "{cartId:'cart-1'}"
        );
        producer.addChild(consumer);

        CallGraphBuilder builder = new CallGraphBuilder(
                new DispatchingSpanFragmentBuilder(new TraceonSpanFragmentBuilders.Kafka())
        );
        Graph graph = builder.build(producer, new TraceonTypePromotionPolicy());
        AsynchronousCallEdge consumption = findEdge(graph, "checkout.orders", "order-service");

        assertTrue(consumption.getDataFlowsTo(consumption).isEmpty());
    }

    private AsynchronousCallEdge findEdge(Graph graph, String from, String to) {
        for (GraphNode node : graph.getNodes()) {
            for (Edge edge : node.getOutgoing()) {
                if (edge instanceof AsynchronousCallEdge asynchronousEdge
                        && from.equals(edge.getFrom().getName())
                        && to.equals(edge.getTo().getName())) {
                    return asynchronousEdge;
                }
            }
        }

        throw new AssertionError("Missing edge " + from + " -> " + to);
    }

    @ParameterizedTest
    @ValueSource(strings = {"consumer", "producer"})
    void connectsFragmentsUsingTheChildMessageInput(String childKind) {
        ClusteredAbstractSpan parentSpan = createSpan("consumer", "order-service", "checkout.orders", "{checkoutId:'checkout-1'}");
        ClusteredAbstractSpan childSpan = createSpan(childKind, "invoice-service", "order.created", "{orderId:'order-1'}");
        parentSpan.addChild(childSpan);
        CallGraphBuilder builder = new CallGraphBuilder(
                new DispatchingSpanFragmentBuilder(new TraceonSpanFragmentBuilders.Kafka()));
        Graph graph = builder.build(parentSpan, new TraceonTypePromotionPolicy());
        String destination = childKind.equals("producer") ? "invoice-service" : "order.created";
        AsynchronousCallEdge connection = findEdge(graph, "order-service", destination);
        assertEquals("order-service", connection.getFrom().getName());
        assertEquals(destination, connection.getTo().getName());
        assertNotNull(connection.getSchema().findDataSchemaEntry("orderId"));
        assertNull(connection.getSchema().findDataSchemaEntry("checkoutId"));
    }

    private ClusteredAbstractSpan createSpan(String kind, String service, String topic, String payload) {
        AbstractSpan span = new AbstractSpan(topic, kind);
        span.getAttributes().put("service.name", service);
        span.getAttributes().put("messaging.system", "kafka");
        span.getAttributes().put("messaging.destination.name", topic);
        span.setSpanData(new SpanData(DataObject.parseData(payload), null));

        return new ClusteredAbstractSpan(span);
    }
}
