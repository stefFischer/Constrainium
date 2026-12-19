package at.sfischer.constraints.data;

import at.sfischer.constraints.model.*;
import org.javatuples.Pair;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

public class InOutputDataCollection extends DataCollection<Pair<DataObject, DataObject>> {

    private final List<Pair<DataObject, DataObject>> dataCollection;

    public InOutputDataCollection() {
        this.dataCollection = new LinkedList<>();
    }

    public static InOutputDataCollection createFromSimpleCollections(SimpleDataCollection in, SimpleDataCollection out){
        if(in.size() != out.size()){
            throw new IllegalArgumentException("Both data collections must have the same size.");
        }

        InOutputDataCollection inOutputDataCollection = new InOutputDataCollection();
        List<DataObject> inData = in.getDataCollection();
        List<DataObject> outData = out.getDataCollection();
        for (int i = 0; i < inData.size(); i++) {
            inOutputDataCollection.addDataEntry(inData.get(i), outData.get(i));
        }

        return inOutputDataCollection;
    }

    public SimpleDataCollection getInputDataCollection(){
        SimpleDataCollection inputs = new SimpleDataCollection();
        for (Pair<DataObject, DataObject> pair : this.dataCollection) {
            inputs.addDataEntry(getInputData(pair));
        }
        return inputs;
    }

    public SimpleDataCollection getOutputDataCollection(){
        SimpleDataCollection outputs = new SimpleDataCollection();
        for (Pair<DataObject, DataObject> pair : this.dataCollection) {
            outputs.addDataEntry(getOutputData(pair));
        }
        return outputs;
    }

    public static DataObject getInputData(Pair<DataObject, DataObject> pair){
        return getInputData(pair, InOutputDataSchema.INPUT_PREFIX);
    }

    public static DataObject getInputData(Pair<DataObject, DataObject> pair, String prefix){
        if(pair.getValue0() == null){
            return new DataObject();
        }
        DataValue<?> val = pair.getValue0().getDataValue(prefix);
        if(val == null || val.getType() != TypeEnum.COMPLEXTYPE){
            return new DataObject();
        }

        return (DataObject)val.getValue();
    }

    public static DataObject getOutputData(Pair<DataObject, DataObject> pair){
        return getOutputData(pair, InOutputDataSchema.OUTPUT_PREFIX);
    }

    public static DataObject getOutputData(Pair<DataObject, DataObject> pair, String prefix){
        if(pair.getValue1() == null){
            return new DataObject();
        }
        DataValue<?> val = pair.getValue1().getDataValue(prefix);
        if(val == null || val.getType() != TypeEnum.COMPLEXTYPE){
            return new DataObject();
        }

        return (DataObject)val.getValue();
    }

    public List<Pair<DataObject, DataObject>> getDataCollection() {
        return dataCollection;
    }

    @Override
    public InOutputDataSchema<SimpleDataSchema> deriveSchema(TypePromotionPolicy typePromotionPolicy) {
        SimpleDataSchema inputSchema = null;
        SimpleDataSchema outputSchema = null;
        for (Pair<DataObject, DataObject> pair : dataCollection) {
            if(inputSchema == null){
                inputSchema = SimpleDataSchema.deriveFromData(getInputData(pair), typePromotionPolicy);
            } else {
                inputSchema.unify(SimpleDataSchema.deriveFromData(getInputData(pair), typePromotionPolicy), typePromotionPolicy);
            }
            if(outputSchema == null){
                outputSchema = SimpleDataSchema.deriveFromData(getOutputData(pair), typePromotionPolicy);
            } else {
                outputSchema.unify(SimpleDataSchema.deriveFromData(getOutputData(pair), typePromotionPolicy), typePromotionPolicy);
            }
        }

        return new InOutputDataSchema<>(inputSchema, outputSchema);
    }

    @Override
    public int size() {
        return this.dataCollection.size();
    }

    @Override
    public List<List<Value<?>>> getAllValues(String valueReference) {
        List<List<Value<?>>> allValues = new LinkedList<>();
        for (Pair<DataObject, DataObject> pair : getDataCollection()) {
            List<Value<?>> values = pair.getValue0().getValues(valueReference);
            if(values == null){
                values = pair.getValue1().getValues(valueReference);
                if(values == null){
                    continue;
                }
            }

            allValues.add(values);
        }

        return allValues;
    }

    @Override
    public List<Map<Variable, Node>> getAllValueCombinations(Set<Variable> variables) {
        List<Map<Variable, Node>> valueCombinations = new LinkedList<>();
        for (Pair<DataObject, DataObject> pair : getDataCollection()) {
            List<Map<Variable, Node>> dataValues0 = Utils.collectValueCombinations(pair.getValue0(), variables);
            List<Map<Variable, Node>> dataValues1 = Utils.collectValueCombinations(pair.getValue1(), variables);
            Utils.addValueCombinations(dataValues0, dataValues1);
            valueCombinations.addAll(dataValues0);
        }
        return valueCombinations;
    }

    private void findAssignableInputFields(List<Pair<Node, Set<Variable>>> terms, Map<Variable, Type> variableTypes){
        Set<DataObject> inputDataCollection = new HashSet<>();
        this.dataCollection.forEach(data -> inputDataCollection.add(data.getValue0()));
        findAssignableFields(terms, variableTypes, variableNodeProvider, inputDataCollection);
    }

    private void findAssignableOutputFields(List<Pair<Node, Set<Variable>>> terms, Map<Variable, Type> variableTypes){
        Set<DataObject> outputDataCollection = new HashSet<>();
        this.dataCollection.forEach(data -> outputDataCollection.add(data.getValue1()));
        findAssignableFields(terms, variableTypes, variableNodeProvider, outputDataCollection);
    }

    @Override
    public boolean applyDataToTerms(List<Node> terms, Map<Variable, Type> variableTypes) {
        List<Pair<Node, Set<Variable>>> termsToAssign = new LinkedList<>();
        terms.forEach(term -> termsToAssign.add(new Pair<>(term, new HashSet<>())));
        findAssignableInputFields(termsToAssign, variableTypes);
        termsToAssign.removeIf(pair -> pair.getValue1().containsAll(variableTypes.keySet()));

        findAssignableOutputFields(termsToAssign, variableTypes);

        terms.clear();
        for (Pair<Node, Set<Variable>> pair : termsToAssign) {
            // Check if all variables have been assigned a field.
            if(pair.getValue1().containsAll(variableTypes.keySet())){
                terms.add(pair.getValue0());
            }
        }

        return !terms.isEmpty();
    }

    @Override
    public int numberOfDataEntries() {
        return this.dataCollection.size();
    }

    @Override
    public void visitDataEntries(Set<String> fieldNames, DataEntryVisitor<Pair<DataObject, DataObject>> visitor) {
        for (Pair<DataObject, DataObject> dataObjectPair : dataCollection) {
            Map<String, Node> inputValues = dataObjectPair.getValue0().getDataValues();
            for (String fieldName : new HashSet<>(inputValues.keySet())) {
                if(!fieldNames.contains(fieldName)){
                    inputValues.remove(fieldName);
                }
            }
            Map<String, Node> outputValues = dataObjectPair.getValue1().getDataValues();
            for (String fieldName : new HashSet<>(outputValues.keySet())) {
                if(!fieldNames.contains(fieldName)){
                    outputValues.remove(fieldName);
                }
            }
            inputValues.putAll(outputValues);
            visitor.visitDataValues(inputValues, dataObjectPair);
        }
    }

    @Override
    public void visitDataObjects(DataObjectVisitor<Pair<DataObject, DataObject>> visitor) {
        for (Pair<DataObject, DataObject> dataEntry : this.dataCollection) {
            DataObject combinedDao = new DataObject();
            combinedDao.putDataValues(dataEntry.getValue0());
            combinedDao.putDataValues(dataEntry.getValue1());
            visitor.visitDataValues(combinedDao, dataEntry);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        InOutputDataCollection that = (InOutputDataCollection) o;
        return Objects.equals(dataCollection, that.dataCollection);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(dataCollection);
    }

    @Override
    public void addDataEntry(Pair<DataObject, DataObject> dataEntry) {
        addDataEntry(dataEntry, InOutputDataSchema.INPUT_PREFIX, InOutputDataSchema.OUTPUT_PREFIX);
    }

    @Override
    public void addExistingDataEntry(Pair<DataObject, DataObject> dataEntry) {
        dataCollection.add(dataEntry);
    }

    public void addDataEntry(Pair<DataObject, DataObject> dataEntry, String inputPrefix, String outputPrefix) {
        DataObject in = new DataObject();
        DataObject out = new DataObject();
        in.putValue(inputPrefix, dataEntry.getValue0());
        out.putValue(outputPrefix, dataEntry.getValue1());

        dataCollection.add(new Pair<>(in, out));
    }

    public void addDataEntry(DataObject in, DataObject out) {
        addDataEntry(new Pair<>(in, out));
    }

    public void addDataEntry(DataObject in, DataObject out, String inputPrefix, String outputPrefix) {
        addDataEntry(new Pair<>(in, out), inputPrefix, outputPrefix);
    }

    @Override
    public void removeDataEntry(Pair<DataObject, DataObject> dataEntry) {
        dataCollection.remove(dataEntry);
    }

    @Override
    public void clear() {
        dataCollection.clear();
    }

    @Override
    public DataCollection<Pair<DataObject, DataObject>> emptyDataCollection() {
        return new InOutputDataCollection();
    }

    @Override
    public DataCollection<Pair<DataObject, DataObject>> clone() {
        InOutputDataCollection clone = new InOutputDataCollection();
        clone.dataCollection.addAll(this.dataCollection);
        return clone;
    }

    public static InOutputDataCollection parseData(Pair<String, String>... data){
        return parseData(Arrays.asList(data));
    }

    public static InOutputDataCollection parseData(Collection<Pair<String, String>> data){
        InOutputDataCollection dataCollection = new InOutputDataCollection();
        for (Pair<String, String> datum : data) {
            DataObject inputDao = DataObject.parseData(datum.getValue0());
            DataObject outputDao = DataObject.parseData(datum.getValue1());
            dataCollection.addDataEntry(new Pair<>(inputDao, outputDao));
        }

        return dataCollection;
    }

    public static InOutputDataCollection parseData(File jsonl) throws IOException {
        InOutputDataCollection dataCollection = new InOutputDataCollection();
        try (BufferedReader reader = Files.newBufferedReader(
                jsonl.toPath(),
                StandardCharsets.UTF_8)) {

            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }

                try {
                    JSONObject object = new JSONObject(new JSONTokener(line));
                    JSONObject input = object.getJSONObject("input");
                    JSONObject output = object.getJSONObject("output");

                    DataObject inputData = DataObject.parseData(input.toString());
                    DataObject outputData = DataObject.parseData(output.toString());

                    dataCollection.dataCollection.add(new Pair<>(inputData, outputData));
                } catch (RuntimeException e) {
                    throw new IOException("Could not parse JSONL line " + lineNumber + " in file " + jsonl, e);
                }
            }
        }

        return dataCollection;
    }

    public void toJsonl(File jsonl) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(
                jsonl.toPath(),
                StandardCharsets.UTF_8)) {

            for (Pair<DataObject, DataObject> data : dataCollection) {
                JSONObject object = new JSONObject();
                object.put("input", new JSONObject(data.getValue0().toJson()));
                object.put("output", new JSONObject(data.getValue1().toJson()));
                writer.write(object.toString());
                writer.newLine();
            }
        }
    }
}
