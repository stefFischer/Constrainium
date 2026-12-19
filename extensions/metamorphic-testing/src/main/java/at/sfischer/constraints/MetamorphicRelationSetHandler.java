package at.sfischer.constraints;

import at.sfischer.constraints.data.DataCollection;
import at.sfischer.constraints.data.DataObject;
import at.sfischer.constraints.data.DataSchema;
import at.sfischer.constraints.data.DataSchemaEntry;
import at.sfischer.constraints.data.EvaluationResults;
import at.sfischer.constraints.data.InOutputDataCollection;
import at.sfischer.constraints.data.InOutputDataSchema;
import at.sfischer.constraints.data.SimpleDataSchema;
import at.sfischer.constraints.data.Utils;
import at.sfischer.constraints.model.BooleanLiteral;
import at.sfischer.constraints.model.ComplexValue;
import at.sfischer.constraints.model.Node;
import at.sfischer.constraints.model.Type;
import at.sfischer.constraints.model.TypeEnum;
import at.sfischer.constraints.model.Value;
import at.sfischer.constraints.model.Variable;
import at.sfischer.constraints.model.VariableVisitor;
import at.sfischer.constraints.model.operators.array.ArrayOperation;
import at.sfischer.driver.DriverException;
import at.sfischer.driver.SystemDriver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class MetamorphicRelationSetHandler implements ConstraintConstructHandler<MetamorphicRelationSetTemplate> {

    private static final Variable PROPERTY_INPUT = new Variable(MetamorphicRelationSetTemplate.PROPERTY_INPUT_VARIABLE);
    private static final Variable SOURCE_OUTPUT = new Variable("sourceOutput");
    private static final Variable FOLLOW_UP_OUTPUT = new Variable("followUpOutput");
    private static final Set<String> ARRAY_VARIABLES = Set.of(
            ArrayOperation.ELEMENT_NAME, ArrayOperation.INDEX_NAME,
            ArrayOperation.LEFT_ELEMENT_NAME, ArrayOperation.RIGHT_ELEMENT_NAME);

    private final SystemDriver driver;

    public MetamorphicRelationSetHandler(SystemDriver driver) {
        this.driver = driver;
    }

    @Override
    public Class<MetamorphicRelationSetTemplate> getSupportedType() {
        return MetamorphicRelationSetTemplate.class;
    }

    @Override
    public void instantiate(MetamorphicRelationSetTemplate construct, DataSchema schema) {
        if (!(schema instanceof InOutputDataSchema<?> inOut)
                || !(inOut.getInputSchema() instanceof SimpleDataSchema inputSchema)
                || !(inOut.getOutputSchema() instanceof SimpleDataSchema outputSchema)) {
            return;
        }

        Map<String, DataSchemaEntry<SimpleDataSchema>> inputFields = fields(inputSchema, "");
        Map<String, DataSchemaEntry<SimpleDataSchema>> outputFields = fields(outputSchema, "");
        List<Transformation> transformations = construct.getTransformations().stream()
                .flatMap(expression -> bindTransformations(expression, inputSchema, inputFields).stream())
                .toList();
        List<Property> properties = construct.getProperties().stream()
                .flatMap(expression -> bindProperties(expression, outputFields).stream())
                .toList();

        for (Property property : properties) {
            DataSchemaEntry<SimpleDataSchema> field = outputFields.get(property.path());
            for (NamedExpression validation : construct.getValidations()) {
                if (!acceptsProperty(validation.expression(), property.type())) {
                    continue;
                }
                
                for (Transformation transformation : transformations) {
                    Candidate candidate = new Candidate(construct, transformation, property, validation,
                            inOut.getInputPrefix(), inOut.getOutputPrefix(), driver);
                    if (!field.constraints.contains(candidate)) {
                        field.potentialConstraints.add(candidate);
                    }
                }
            }
        }
    }

    private static Map<String, DataSchemaEntry<SimpleDataSchema>> fields(SimpleDataSchema schema, String prefix) {
        Map<String, DataSchemaEntry<SimpleDataSchema>> fields = new LinkedHashMap<>();
        for (String name : schema.getSchemaEntryNames().stream().sorted().toList()) {
            String path = prefix + name;
            DataSchemaEntry<SimpleDataSchema> entry = schema.getSchemaEntry(name);
            fields.put(path, entry);
            if (entry.type == TypeEnum.COMPLEXTYPE && entry.dataSchema != null) {
                fields.putAll(fields(entry.dataSchema, path + "."));
            }
        }

        return fields;
    }

    private static List<Transformation> bindTransformations(NamedExpression expression, SimpleDataSchema schema,
            Map<String, DataSchemaEntry<SimpleDataSchema>> fields) {
        Node term = expression.expression();
        LinkedHashSet<Variable> variables = new LinkedHashSet<>();
        term.visitNodes((VariableVisitor) variable -> {
            if (!ARRAY_VARIABLES.contains(variable.getName())) {
                variables.add(variable);
            }
        });
        if (variables.isEmpty()) {
            return List.of();
        }

        // The first input variable identifies the field to update.
        Variable target = variables.getFirst();
        Map<Variable, Type> types = term.inferVariableTypes();
        Map<Variable, Type> otherPlaceholders = new HashMap<>();
        for (Variable variable : variables) {
            if (!variable.equals(target) && !fields.containsKey(variable.getName())) {
                otherPlaceholders.put(variable, types.getOrDefault(variable, TypeEnum.ANY));
            }
        }

        List<Transformation> transformations = new ArrayList<>();
        Type targetType = types.getOrDefault(target, TypeEnum.ANY);
        List<String> targetPaths = fields.containsKey(target.getName())
                ? (acceptsType(fields.get(target.getName()).type, targetType) ? List.of(target.getName()) : List.of())
                : compatiblePaths(fields, targetType);
        for (String path : targetPaths) {
            Node bound = term.setVariableValue(target, new Variable(path));
            List<Node> boundTerms = otherPlaceholders.isEmpty() ? List.of(bound)
                    : schema.applyDataToTerms(bound, otherPlaceholders);
            for (Node boundTerm : boundTerms) {
                transformations.add(new Transformation(path, new NamedExpression(expression.name(), boundTerm)));
            }
        }

        return transformations;
    }

    private static List<Property> bindProperties(NamedExpression expression,
            Map<String, DataSchemaEntry<SimpleDataSchema>> fields) {
        Node term = expression.expression();
        Set<Variable> variables = term.findInvolvedVariables();
        if (!variables.contains(PROPERTY_INPUT)) {
            return fields.keySet().stream()
                    .filter(path -> variables.contains(new Variable(path)))
                    .findFirst()
                    .or(() -> fields.keySet().stream().findFirst())
                    .map(path -> List.of(new Property(path, expression, term.getReturnType(), false)))
                    .orElseGet(List::of);
        }

        Type inputType = term.inferVariableTypes().getOrDefault(PROPERTY_INPUT, TypeEnum.ANY);
        return compatiblePaths(fields, inputType).stream()
                .map(path -> {
                    Type type = term.equals(PROPERTY_INPUT) ? fields.get(path).type : term.getReturnType();
                    return new Property(path, expression, type, true);
                })
                .toList();
    }

    private static List<String> compatiblePaths(Map<String, DataSchemaEntry<SimpleDataSchema>> fields, Type expectedType) {
        return fields.entrySet().stream()
                .filter(field -> acceptsType(field.getValue().type, expectedType))
                .map(Map.Entry::getKey)
                .toList();
    }

    private static boolean acceptsProperty(Node validation, Type propertyType) {
        Map<Variable, Type> types = validation.inferVariableTypes();
        return acceptsType(propertyType, types.getOrDefault(SOURCE_OUTPUT, TypeEnum.ANY))
                && acceptsType(propertyType, types.getOrDefault(FOLLOW_UP_OUTPUT, TypeEnum.ANY));
    }

    private static boolean acceptsType(Type actual, Type expected) {
        return expected == TypeEnum.ANY || actual.canAssignTo(expected);
    }

    @Override
    public <SCHEMA extends DataSchema, DATA> EvaluationResults<SCHEMA, DATA> evaluate(
            MetamorphicRelationSetTemplate construct, DataSchema schema, DataCollection<DATA> data) {
        EvaluationResults<SCHEMA, DATA> results = new EvaluationResults<>();
        if (!(schema instanceof InOutputDataSchema<?>) || !(data instanceof InOutputDataCollection)) {
            return results;
        }

        Map<DataSchemaEntry<SCHEMA>, Set<IConstraint>> confirmed = new HashMap<>();
        Map<DataSchemaEntry<SCHEMA>, Set<IConstraint>> potential = new HashMap<>();
        schema.collectAllConstraints(confirmed, potential, construct);

        Map<Transformation, List<CandidateEvaluation<DATA>>> groups = new LinkedHashMap<>();
        collectEvaluations(confirmed, groups, results, data, false);
        collectEvaluations(potential, groups, results, data, true);
        if (!groups.isEmpty()) {
            data.visitDataObjects((observation, dataEntry) -> groups.values().forEach(
                    group -> evaluateGroup(group, observation, dataEntry)));
        }
        return results;
    }

    private static <S extends DataSchema, D> void collectEvaluations(Map<DataSchemaEntry<S>, Set<IConstraint>> candidates,
            Map<Transformation, List<CandidateEvaluation<D>>> groups, EvaluationResults<S, D> results,
            DataCollection<D> data, boolean potential) {
        candidates.forEach((field, constraints) -> {
            for (IConstraint constraint : constraints) {
                if (constraint instanceof Candidate candidate) {
                    ConstraintResults<D> result = potential ? results.getPotentialConstraintResults(field, candidate, data)
                            : results.getConstraintResults(field, candidate, data);
                    groups.computeIfAbsent(candidate.transformation(), key -> new ArrayList<>())
                            .add(new CandidateEvaluation<>(candidate, result));
                }
            }
        });
    }

    private <D> void evaluateGroup(List<CandidateEvaluation<D>> group, DataObject observation, D dataEntry) {
        Candidate first = group.getFirst().candidate();
        OutputPair outputs = runFollowUp(first, driver, observation);
        Map<Property, Map<Variable, Node>> propertyValues = new HashMap<>();
        for (CandidateEvaluation<D> evaluation : group) {
            Candidate candidate = evaluation.candidate();
            Map<Variable, Node> values = propertyValues.computeIfAbsent(candidate.property(),
                    property -> extractProperties(property, outputs));
            evaluateValidation(candidate.validation().expression(), values, dataEntry, evaluation.results());
        }
    }

    private static OutputPair runFollowUp(Candidate candidate, SystemDriver driver, DataObject observation) {
        Value<?> input = fieldValue(observation, candidate.inputPrefix());
        Value<?> output = fieldValue(observation, candidate.outputPrefix());
        if (!(input instanceof ComplexValue sourceInput) || !(output instanceof ComplexValue sourceOutput)) {
            return null;
        }

        DataObject transformedInput = transform(candidate.transformation(), sourceInput.getValue());
        if (transformedInput == null) {
            return null;
        }

        try {
            DataObject followUp = driver.execute(transformedInput);
            return followUp == null ? null : new OutputPair(sourceOutput.getValue(), followUp);
        } catch (DriverException e) {
            throw new IllegalStateException("Could not execute follow-up for " + candidate.derivedFrom().getName(), e);
        }
    }

    private static DataObject transform(Transformation transformation, DataObject input) {
        if (fieldValue(input, transformation.path()) == null) {
            return null;
        }

        Value<?> replacement = evaluateValue(transformation.expression().expression(), input);
        if (replacement == null) {
            return null;
        }

        DataObject transformed = input.clone();
        transformed.putNodeValue(transformation.path(), replacement);
        return transformed;
    }

    private static Map<Variable, Node> extractProperties(Property property, OutputPair outputs) {
        if (outputs == null) {
            return Map.of();
        }

        Value<?> source = extractProperty(property, outputs.source());
        Value<?> followUp = extractProperty(property, outputs.followUp());
        return source == null || followUp == null ? Map.of() : Map.of(SOURCE_OUTPUT, source, FOLLOW_UP_OUTPUT, followUp);
    }

    private static Value<?> extractProperty(Property property, DataObject output) {
        Node expression = property.expression().expression();
        if (property.bindInput()) {
            Value<?> value = fieldValue(output, property.path());
            if (value == null) {
                return null;
            }

            expression = expression.setVariableValue(PROPERTY_INPUT, value);
        }

        return evaluateValue(expression, output);
    }

    private static Value<?> evaluateValue(Node expression, DataObject data) {
        Set<Variable> variables = expression.findInvolvedVariables();
        List<Map<Variable, Node>> combinations = Utils.collectValueCombinations(data, variables);
        if (combinations.isEmpty()) {
            // Some expressions supply a fallback for an absent field.
            combinations = List.of(Map.of());
        }

        for (Map<Variable, Node> values : combinations) {
            if (expression.setVariableValues(values).evaluate() instanceof Value<?> value) {
                return value;
            }
        }

        return null;
    }

    private static Value<?> fieldValue(DataObject data, String path) {
        List<Value<?>> values = data.getValues(path);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    private static <D> void evaluateValidation(Node validation, Map<Variable, Node> properties, D dataEntry, ConstraintResults<D> results) {
        List<Map<Variable, Node>> values = properties.isEmpty() ? List.of() : List.of(properties);
        ApplicationResult result = ApplicationResult.applyData(validation, values, BooleanLiteral.class, BooleanLiteral::getValue);
        ApplicationResult.updateConstraintResults(result, dataEntry, results);
    }

    @Override
    public <SCHEMA extends DataSchema, DATA> void retain(MetamorphicRelationSetTemplate construct,
            DataSchema schema, EvaluationResults<SCHEMA, DATA> results) {
        results.getPotentialConstraintResults().forEach((field, evaluations) -> {
            for (ConstraintResults<DATA> evaluation : evaluations) {
                IConstraint constraint = evaluation.constraint();
                if (constraint.derivedFrom() != construct || !field.potentialConstraints.contains(constraint)) {
                    continue;
                }

                boolean keep = construct.getRetentionPolicy().includeConstraint(evaluation);
                field.potentialConstraints.remove(constraint);
                if (keep) {
                    field.constraints.add(constraint);
                }
            }
        });
    }

    private record Transformation(String path, NamedExpression expression) {}

    private record Property(String path, NamedExpression expression, Type type, boolean bindInput) {}

    private record OutputPair(DataObject source, DataObject followUp) {}

    private record CandidateEvaluation<D>(Candidate candidate, ConstraintResults<D> results) {}

    private record Candidate(MetamorphicRelationSetTemplate derivedFrom, Transformation transformation,
            Property property, NamedExpression validation, String inputPrefix, String outputPrefix, SystemDriver driver)
            implements IConstraint {

        @Override
        public <D> void evaluate(DataObject observation, D dataEntry, ConstraintResults<D> results) {
            OutputPair outputs = runFollowUp(this, driver, observation);
            evaluateValidation(validation.expression(), extractProperties(property, outputs), dataEntry, results);
        }

        @Override
        public String toString() {
            return transformation + " -> " + property + " -> " + validation;
        }
    }
}
