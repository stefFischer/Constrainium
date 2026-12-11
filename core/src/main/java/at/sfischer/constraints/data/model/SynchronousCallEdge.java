package at.sfischer.constraints.data.model;

import at.sfischer.constraints.data.*;
import at.sfischer.constraints.miner.ConstraintPolicy;
import at.sfischer.constraints.model.Node;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

public class SynchronousCallEdge extends CallEdge {

    private InOutputDataSchema<SimpleDataSchema> schema;

    public SynchronousCallEdge(GraphNode from, GraphNode to) {
        super(from, to);
    }

    public SynchronousCallEdge(GraphNode from, GraphNode to, InOutputDataSchema<SimpleDataSchema> schema) {
        super(from, to);
        this.schema = schema;
    }

    @Override
    public InOutputDataSchema<SimpleDataSchema> getSchema() {
        if (schema == null) {
            throw new IllegalStateException("Finalize the graph before reading its schemas.");
        }

        return schema;
    }

    @Override
    protected Edge merge(GraphNode from, GraphNode to, List<Edge> originals, TypePromotionPolicy policy) {
        List<InOutputDataSchema<SimpleDataSchema>> schemas = originals.stream().map(SynchronousCallEdge.class::cast)
                .map(SynchronousCallEdge::getSchema).toList();
        String inputPrefix = schema.getInputPrefix();
        String outputPrefix = schema.getOutputPrefix();
        for (var candidate : schemas) {
            if (!inputPrefix.equals(candidate.getInputPrefix()) || !outputPrefix.equals(candidate.getOutputPrefix())) {
                throw new IllegalArgumentException("Cannot merge different input/output prefixes on edge " + this);
            }
        }
        var merged = new InOutputDataSchema<>(
                mergeSchemas(schemas.stream().map(InOutputDataSchema::getInputSchema).toList(), policy),
                mergeSchemas(schemas.stream().map(InOutputDataSchema::getOutputSchema).toList(), policy),
                inputPrefix, outputPrefix);
        return createMergedEdge(from, to, merged);
    }

    protected SynchronousCallEdge createMergedEdge(GraphNode from, GraphNode to,
                                                   InOutputDataSchema<SimpleDataSchema> mergedSchema) {
        return new SynchronousCallEdge(from, to, mergedSchema);
    }

    @Override
    protected void deriveSchema(TypePromotionPolicy policy) {
        checkMutable();
        if (hasData()) {
            schema = collectedData().deriveSchema(policy);
        } else if (schema == null) {
            schema = new InOutputDataSchema<>(new SimpleDataSchema(), new SimpleDataSchema());
        }
    }

    @Override
    protected List<DataFlow> deriveDataFlows(String traceId, DataCollection<?> fromData, CallEdge to,
                                             DataCollection<?> toData, TypePromotionPolicy typePromotionPolicy,
                                             Collection<? extends Node> additionalTerms,
                                             ConstraintPolicy retentionPolicy) {
        // An earlier call's response is available to a later call made by the same node.
        if (getFrom() == to.getFrom()) {
            if (fromData instanceof InOutputDataCollection sourceData) {
                InOutputDataCollection responseToRequest = InOutputDataCollection.createFromSimpleCollections(
                        sourceData.getOutputDataCollection(), getData(toData)
                );
                DataFlow dataFlow = new DataFlow(traceId, this, to);
                dataFlow.inferDataFlows(responseToRequest, schema.getOutputSchema(), getSchema(to.getSchema()),
                        typePromotionPolicy, additionalTerms, retentionPolicy);
                return List.of(dataFlow);
            }

            return List.of();
        }

        List<DataFlow> flows = new ArrayList<>();
        if(to instanceof SynchronousCallEdge){
            if(fromData instanceof InOutputDataCollection && toData instanceof InOutputDataCollection){
                InOutputDataCollection inOut = InOutputDataCollection.createFromSimpleCollections(
                        ((InOutputDataCollection) toData).getOutputDataCollection(),
                        ((InOutputDataCollection) fromData).getOutputDataCollection()
                );
                DataFlow dataFlow = new DataFlow(traceId, to, this);
                dataFlow.inferDataFlows(inOut, ((SynchronousCallEdge) to).getSchema().getOutputSchema(),
                        this.schema.getOutputSchema(), typePromotionPolicy, additionalTerms, retentionPolicy);
                flows.add(dataFlow);
            }
        }

        InOutputDataCollection inOut = InOutputDataCollection.createFromSimpleCollections(getData(fromData), getData(toData));
        DataFlow dataFlow = new DataFlow(traceId, this, to);
        dataFlow.inferDataFlows(inOut, schema.getInputSchema(), getSchema(to.getSchema()),
                typePromotionPolicy, additionalTerms, retentionPolicy);
        flows.add(dataFlow);
        return flows;
    }

    private SimpleDataCollection getData(DataCollection<?> data){
        if(data instanceof SimpleDataCollection){
            return (SimpleDataCollection) data;
        }

        if(data instanceof InOutputDataCollection){
            return ((InOutputDataCollection) data).getInputDataCollection();
        }

        throw new IllegalArgumentException("Data type " + data.getClass().getCanonicalName() + " is not supported.");
    }

    private SimpleDataSchema getSchema(DataSchema schema){
        if(schema instanceof SimpleDataSchema){
            return (SimpleDataSchema) schema;
        }

        if(schema instanceof InOutputDataSchema){
            return getSchema(((InOutputDataSchema<?>) schema).getInputSchema());
        }

        throw new IllegalArgumentException("Data type " + schema.getClass().getCanonicalName() + " is not supported.");
    }
}
