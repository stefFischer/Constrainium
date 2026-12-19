package at.sfischer.constraints;

import at.sfischer.constraints.miner.ConstraintPolicy;
import at.sfischer.constraints.model.Node;
import at.sfischer.constraints.model.Variable;

import java.util.List;
import java.util.stream.Stream;

public class MetamorphicRelationSetTemplate implements ConstraintConstruct {

    public static final String PROPERTY_INPUT_VARIABLE = "x";

    private final String name;
    private final List<NamedExpression> transformations;
    private final List<NamedExpression> properties;
    private final List<NamedExpression> validations;
    private final ConstraintPolicy retentionPolicy;

    public MetamorphicRelationSetTemplate(
            String name,
            List<NamedExpression> transformations,
            List<NamedExpression> validations,
            ConstraintPolicy retentionPolicy) {
        this(name, transformations, List.of(), validations, retentionPolicy);
    }

    public MetamorphicRelationSetTemplate(
            String name,
            List<NamedExpression> transformations,
            List<NamedExpression> properties,
            List<NamedExpression> validations,
            ConstraintPolicy retentionPolicy) {

        this.name = name;
        this.transformations = List.copyOf(transformations);
        this.properties = properties.isEmpty()
                ? List.of(new NamedExpression(null, new Variable(PROPERTY_INPUT_VARIABLE)))
                : List.copyOf(properties);
        this.validations = List.copyOf(validations);
        this.retentionPolicy = retentionPolicy;
    }

    public String getName() {
        return name;
    }

    public List<NamedExpression> getTransformations() {
        return transformations;
    }

    /**
     * Expressions that can be applied to each run's output by binding {@value #PROPERTY_INPUT_VARIABLE}.
     * The default expression passes through the bound output.
     */
    public List<NamedExpression> getProperties() {
        return properties;
    }

    public List<NamedExpression> getValidations() {
        return validations;
    }

    public ConstraintPolicy getRetentionPolicy() {
        return retentionPolicy;
    }

    @Override
    public List<Node> getTerms() {
        return Stream.of(transformations, properties, validations)
                .flatMap(List::stream)
                .map(NamedExpression::expression)
                .toList();
    }
}
