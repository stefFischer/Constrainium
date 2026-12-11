package at.sfischer.constraints.data.model;

import at.sfischer.constraints.data.DataCollection;
import at.sfischer.constraints.data.DataSchema;
import at.sfischer.constraints.data.DataSchemaEntry;
import at.sfischer.constraints.data.InOutputDataSchema;
import at.sfischer.constraints.data.SimpleDataSchema;
import at.sfischer.constraints.data.TypePromotionPolicy;
import at.sfischer.constraints.data.InOutputDataCollection;
import at.sfischer.constraints.data.DataObject;
import at.sfischer.constraints.miner.ConstraintPolicy;
import at.sfischer.constraints.miner.NoViolationsPolicy;
import at.sfischer.constraints.model.Node;
import at.sfischer.constraints.model.Type;
import at.sfischer.constraints.model.TypeEnum;
import org.javatuples.Pair;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.HashMap;
import java.util.Collections;
import java.util.Objects;
import java.util.Set;

public abstract class CallEdge extends Edge {

    private final List<DataFlow> dataFlows = new ArrayList<>();
    private final Map<String, InOutputDataCollection> dataByTrace = new LinkedHashMap<>();
    private final Map<String, List<CallTiming>> timingsByTraceId = new LinkedHashMap<>();

    public CallEdge(GraphNode from, GraphNode to) {
        super(from, to);
    }

    public void addTiming(String traceId, CallTiming timing) {
        checkMutable();
        Objects.requireNonNull(traceId, "traceId");
        Objects.requireNonNull(timing, "timing");
        timingsByTraceId.computeIfAbsent(traceId, ignored -> new ArrayList<>()).add(timing);
    }

    public Map<String, List<CallTiming>> getTimingsByTraceId() {
        Map<String, List<CallTiming>> snapshot = new LinkedHashMap<>();
        timingsByTraceId.forEach((traceId, timings) -> snapshot.put(traceId, List.copyOf(timings)));
        return Collections.unmodifiableMap(snapshot);
    }

    public List<DataFlow> getDataFlows() {
        return Collections.unmodifiableList(dataFlows);
    }

    public List<DataFlow> getDataFlowsTo(CallEdge target) {
        return dataFlows.stream().filter(df -> df.getTo() == target).toList();
    }

    public void addDataFlow(DataFlow dataFlow){
        checkMutable();
        this.dataFlows.add(dataFlow);
    }

    /** Appends paired rows and returns their starting index within this trace's collection. */
    public int addData(String traceId, InOutputDataCollection data) {
        checkMutable();
        Objects.requireNonNull(traceId, "traceId");
        InOutputDataCollection stored = dataByTrace.get(traceId);
        int start = stored == null ? 0 : stored.size();
        if (data.size() == 0) {
            return start;
        }

        if (stored == null) {
            stored = new InOutputDataCollection();
            dataByTrace.put(traceId, stored);
        }
        appendCopy(data, stored);
        return start;
    }

    public int addData(String traceId, DataObject input, DataObject output) {
        InOutputDataCollection row = new InOutputDataCollection();
        row.addDataEntry(input == null ? new DataObject() : input, output == null ? new DataObject() : output);
        return addData(traceId, row);
    }

    /** Returns defensive copies; rows in the stored collections are append-only until finalization. */
    public Map<String, InOutputDataCollection> getDataByTrace() {
        Map<String, InOutputDataCollection> copy = new LinkedHashMap<>();
        for (Map.Entry<String, InOutputDataCollection> entry : dataByTrace.entrySet()) {
            InOutputDataCollection data = new InOutputDataCollection();
            appendCopy(entry.getValue(), data);
            copy.put(entry.getKey(), data);
        }

        return Collections.unmodifiableMap(copy);
    }

    public boolean hasData() {
        return !dataByTrace.isEmpty();
    }

    public Set<String> getTraceIds() {
        Set<String> traceIds = new LinkedHashSet<>(dataByTrace.keySet());
        traceIds.addAll(timingsByTraceId.keySet());
        return Collections.unmodifiableSet(traceIds);
    }

    private static void appendCopy(InOutputDataCollection source, InOutputDataCollection target) {
        for (Pair<DataObject, DataObject> row : source.getDataCollection()) {
            target.addDataEntry(InOutputDataCollection.getInputData(row).clone(),
                    InOutputDataCollection.getOutputData(row).clone());
        }
    }

    Pair<DataObject, DataObject> dataRow(String traceId, int index) {
        InOutputDataCollection data = dataByTrace.get(traceId);
        if (data == null || index < 0 || index >= data.size()) {
            throw new IllegalArgumentException("No data row " + index + " for trace '" + traceId + "'.");
        }

        return data.getDataCollection().get(index);
    }

    void appendRowTo(String traceId, int index, InOutputDataCollection target) {
        Pair<DataObject, DataObject> row = dataRow(traceId, index);
        target.addDataEntry(InOutputDataCollection.getInputData(row), InOutputDataCollection.getOutputData(row));
    }

    protected InOutputDataCollection collectedData() {
        InOutputDataCollection data = new InOutputDataCollection();
        for (InOutputDataCollection trace : dataByTrace.values()) {
            data.getDataCollection().addAll(trace.getDataCollection());
        }

        return data;
    }

    protected abstract void deriveSchema(TypePromotionPolicy policy);

    void clearDataFlows() {
        dataFlows.clear();
    }

    void discardData() {
        dataByTrace.clear();
    }

    @Override
    void freeze() {
        for (DataFlow flow : dataFlows) {
            flow.freeze();
        }
        super.freeze();
    }

    public void inferDataFlows(String traceId, DataCollection<?> fromData, CallEdge to, DataCollection<?> toData){
        inferDataFlows(traceId, fromData, to , toData, null);
    }

    public void inferDataFlows(String traceId, DataCollection<?> fromData, CallEdge to, DataCollection<?> toData,
                               TypePromotionPolicy typePromotionPolicy) {
        inferDataFlows(traceId, fromData, to, toData, typePromotionPolicy, List.of());
    }

    public void inferDataFlows(String traceId, DataCollection<?> fromData, CallEdge to, DataCollection<?> toData,
                               TypePromotionPolicy typePromotionPolicy, Collection<? extends Node> additionalTerms) {
        inferDataFlows(traceId, fromData, to, toData, typePromotionPolicy, additionalTerms, new NoViolationsPolicy());
    }

    public void inferDataFlows(String traceId, DataCollection<?> fromData, CallEdge to, DataCollection<?> toData,
                               TypePromotionPolicy typePromotionPolicy, Collection<? extends Node> additionalTerms,
                               ConstraintPolicy retentionPolicy) {
        checkMutable();
        to.checkMutable();
        Objects.requireNonNull(retentionPolicy, "retentionPolicy");
        for (DataFlow flow : deriveDataFlows(traceId, fromData, to, toData, typePromotionPolicy,
                additionalTerms, retentionPolicy)) {
            flow.getFrom().addDataFlow(flow);
        }
    }

    void inferDataFlows(List<CallRelation> comparableCalls, TypePromotionPolicy policy,
                        Collection<? extends Node> additionalTerms, ConstraintPolicy retentionPolicy) {
        checkMutable();
        CallRelation first = comparableCalls.getFirst();
        CallEdge target = first.target();
        target.checkMutable();
        InOutputDataCollection sourceData = new InOutputDataCollection();
        InOutputDataCollection targetData = new InOutputDataCollection();
        for (CallRelation relation : comparableCalls) {
            appendRowTo(relation.traceId(), relation.sourceRow(), sourceData);
            target.appendRowTo(relation.traceId(), relation.targetRow(), targetData);
        }

        List<DataFlow> accepted = deriveDataFlows(first.traceId(), sourceData, target, targetData, policy,
                additionalTerms, retentionPolicy);
        for (DataFlow flow : accepted) {
            for (CallRelation relation : comparableCalls) {
                flow.getFrom().addDataFlow(flow.forOccurrence(relation));
            }
        }
    }

    protected abstract List<DataFlow> deriveDataFlows(String traceId, DataCollection<?> fromData, CallEdge to,
                                                     DataCollection<?> toData, TypePromotionPolicy policy,
                                                     Collection<? extends Node> additionalTerms,
                                                     ConstraintPolicy retentionPolicy);

    public abstract DataSchema getSchema();

    protected static SimpleDataSchema mergeSchemas(List<SimpleDataSchema> schemas, TypePromotionPolicy policy) {
        SimpleDataSchema merged = new SimpleDataSchema();
        mergeSchemaFields(merged, schemas, policy);
        return merged;
    }

    private static void mergeSchemaFields(SimpleDataSchema merged, List<SimpleDataSchema> schemas,
                                          TypePromotionPolicy policy) {
        Map<String, List<DataSchemaEntry<SimpleDataSchema>>> fields = new LinkedHashMap<>();
        for (SimpleDataSchema schema : schemas) {
            for (String name : schema.getSchemaEntryNames()) {
                fields.computeIfAbsent(name, ignored -> new ArrayList<>()).add(schema.getSchemaEntry(name));
            }
        }

        for (var field : fields.entrySet()) {
            String name = field.getKey();
            var entries = field.getValue();
            boolean mandatory = entries.size() == schemas.size() && entries.stream().allMatch(entry -> entry.mandatory);
            List<SimpleDataSchema> nested = entries.stream().map(entry -> entry.dataSchema).filter(Objects::nonNull).toList();
            // These factories install the field and its parent links in the destination schema.
            var result = nested.isEmpty() ? merged.stringEntry(name, mandatory) : merged.objectEntry(name, mandatory);
            Type type = entries.getFirst().type;
            result.constraints.addAll(entries.getFirst().constraints);
            for (var entry : entries) {
                type = promote(type, entry, policy);
                result.constraints.retainAll(entry.constraints);
                result.potentialConstraints.addAll(entry.potentialConstraints);
                result.potentialConstraints.addAll(entry.constraints);
            }
            result.type = type;
            result.potentialConstraints.removeAll(result.constraints);
            if (!nested.isEmpty()) {
                mergeSchemaFields(result.dataSchema, nested, policy);
            }
        }
    }

    private static Type promote(Type current, DataSchemaEntry<SimpleDataSchema> entry, TypePromotionPolicy policy) {
        Type candidate = entry.type;
        if (current == TypeEnum.ANY || candidate == TypeEnum.ANY) {
            return TypeEnum.ANY;
        }
        if (candidate.canAssignTo(current)) {
            return current;
        }
        if (current.canAssignTo(candidate)) {
            return candidate;
        }
        Type promoted = policy == null ? null : policy.promote(current, candidate);
        if (promoted == null) {
            throw new IllegalArgumentException("Incompatible types for " + entry.getQualifiedName()
                    + ": " + current + " and " + candidate);
        }
        return promoted;
    }

    Map<String, DataSchemaEntry<SimpleDataSchema>> fieldsByQualifiedName() {
        Map<String, DataSchemaEntry<SimpleDataSchema>> fields = new HashMap<>();
        indexFields(getSchema(), fields);
        return fields;
    }

    private static void indexFields(DataSchema schema, Map<String, DataSchemaEntry<SimpleDataSchema>> fields) {
        if (schema instanceof InOutputDataSchema<?> inOut) {
            indexFields(inOut.getInputSchema(), fields);
            indexFields(inOut.getOutputSchema(), fields);
        } else if (schema instanceof SimpleDataSchema simple) {
            for (String name : simple.getSchemaEntryNames()) {
                var entry = simple.getSchemaEntry(name);
                if (fields.putIfAbsent(entry.getQualifiedName(), entry) != null) {
                    throw new IllegalArgumentException("Ambiguous qualified field name: " + entry.getQualifiedName());
                }
                if (entry.dataSchema != null) {
                    indexFields(entry.dataSchema, fields);
                }
            }
        }
    }
}
