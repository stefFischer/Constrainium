import at.sfischer.constraints.data.*;
import at.sfischer.constraints.data.model.*;
import at.sfischer.constraints.data.model.utils.GraphJsonExporter;
import at.sfischer.constraints.model.ArrayType;
import at.sfischer.constraints.model.TypeEnum;
import java.nio.file.Path;

/** Generate the checked-in sample using the repository's actual exporter. */
public class GenerateSample {
    public static void main(String[] args) throws Exception {
        Graph g = new Graph();
        GraphNode gateway = g.getOrCreateNode(new GraphNode("gateway", "API Gateway", "gateway"));
        GraphNode orders = g.getOrCreateNode(new GraphNode("orders", "Order Service", "service"));
        GraphNode inventory = g.getOrCreateNode(new GraphNode("inventory", "Inventory", "service"));
        GraphNode database = g.getOrCreateNode(new GraphNode("database", "Orders Database", "database"));
        GraphNode events = g.getOrCreateNode(new GraphNode("events", "Event Worker", "worker"));
        g.getOrCreateNode(new GraphNode("isolated", "Disconnected Service"));
        g.addEntryNode(gateway);

        SimpleDataSchema request = new SimpleDataSchema(), response = new SimpleDataSchema();
        var requestId = request.stringEntry("id", true);
        var products = request.objectArrayEntry("products", true);
        var sku = products.dataSchema.stringEntry("sku", true);
        products.dataSchema.integerEntry("quantity", true);
        products.dataSchema.arrayEntryFor(new ArrayType(TypeEnum.INTEGER), "matrix", false);
        var responseId = response.stringEntry("id", true);
        response.stringEntry("status", true);
        var call = new SynchronousCallEdge(gateway, orders, new InOutputDataSchema<>(request, response, "request", "response"));

        SimpleDataSchema stockRequest = new SimpleDataSchema(), stockResponse = new SimpleDataSchema();
        var stockSku = stockRequest.stringEntry("sku", true);
        stockResponse.booleanEntry("available", true);
        var stock = new SynchronousCallEdge(orders, inventory, new InOutputDataSchema<>(stockRequest, stockResponse));

        SimpleDataSchema queryInput = new SimpleDataSchema(), queryOutput = new SimpleDataSchema();
        var queryId = queryInput.stringEntry("id", true);
        var rowId = queryOutput.objectArrayEntry("rows", false).dataSchema.stringEntry("id", true);
        var query = new DatabaseQueryEdge(orders, database, new InOutputDataSchema<>(queryInput, queryOutput), "SELECT id FROM orders WHERE id = ?");
        // The parallel edge is finalized with empty request and response schemas.
        new SynchronousCallEdge(gateway, orders);
        SimpleDataSchema eventSchema = new SimpleDataSchema();
        var eventId = eventSchema.stringEntry("id", true);
        var event = new AsynchronousCallEdge(orders, events, eventSchema);
        new DependencyEdge(events, gateway);
        new DependencyEdge(events, events);

        flow("trace-order-001", call, stock, sku, stockSku);
        flow("trace-order-001", call, query, requestId, queryId);
        flow("trace-order-001", query, call, rowId, responseId);
        flow("trace-order-001", call, event, responseId, eventId);
        // Explicit field-flow cycle, independent of service adjacency.
        flow("trace-cycle-002", event, call, eventId, responseId);

        String orderTrace = "trace-order-001";
        timing(orderTrace, call, 4, 88);
        timing(orderTrace, stock, 8, 38);
        timing(orderTrace, query, 18, 19);
        timing(orderTrace, event, 76, 16);
        timing(orderTrace, call, 6, 124);
        timing(orderTrace, stock, 12, 60);
        timing(orderTrace, stock, 76, 19);
        timing(orderTrace, query, 27, 22);
        timing("trace-cycle-002", call, 3, 32);
        timing("trace-cycle-002", event, 19, 6);
        g.finalizeGraph();
        GraphJsonExporter.write(g, Path.of(args[0]));
    }

    private static void timing(String traceId, CallEdge edge, long delayMs, long durationMs) {
        edge.addTiming(traceId, new CallTiming(delayMs * 1_000_000, durationMs * 1_000_000));
    }

    private static void flow(String trace, CallEdge from, CallEdge to,
                             DataSchemaEntry<SimpleDataSchema> source, DataSchemaEntry<SimpleDataSchema> target) {
        DataFlow flow = new DataFlow(trace, from, to);
        flow.addMapping(source, target);
        from.addDataFlow(flow);
    }
}
