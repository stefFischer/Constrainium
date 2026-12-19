package at.sfischer.constraints;

import at.sfischer.constraints.data.DataObject;
import at.sfischer.constraints.data.DataSchemaEntry;
import at.sfischer.constraints.data.EvaluationResults;
import at.sfischer.constraints.data.InOutputDataCollection;
import at.sfischer.constraints.data.InOutputDataSchema;
import at.sfischer.constraints.data.SimpleDataSchema;
import at.sfischer.constraints.parser.ConstraintDslParser;
import at.sfischer.constraints.parser.ConstraintDslScanner;
import at.sfischer.constraints.parser.ParseException;
import at.sfischer.driver.DriverException;
import at.sfischer.driver.SystemDriver;
import org.javatuples.Pair;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class MetamorphicRelationSetHandlerTest {

    @Test
    void sharesFollowUpAcrossPropertiesAndValidationsAndRetainsPassingRelations()
            throws IOException, ParseException, DriverException {
        MetamorphicRelationSetTemplate template = parse("""
                MRS Forecast:
                    transformations: {@shift: request.offset + request.step}
                    properties: {
                        @mean: arrays.average(x)
                        @max: arrays.max(x)
                    }
                    validations: {
                        @increases: sourceOutput < followUpOutput
                        @decreases: sourceOutput > followUpOutput
                    }
                """);
        InOutputDataCollection data = InOutputDataCollection.parseData(
                new Pair<>("{request:{offset:1,step:2}}", "{forecast:[1,9], status:200}"));
        InOutputDataSchema<SimpleDataSchema> schema = data.deriveSchema(null);
        DataSchemaEntry<SimpleDataSchema> forecast = schema.findDataSchemaEntry("output.forecast");
        DataSchemaEntry<SimpleDataSchema> status = schema.findDataSchemaEntry("output.status");
        DataObject transformedInput = DataObject.parseData("{request:{offset:3.0,step:2}}");
        SystemDriver driver = mock(SystemDriver.class);
        when(driver.execute(transformedInput)).thenReturn(DataObject.parseData("{forecast:[6,6], status:200}"));
        MetamorphicRelationSetHandler handler = new MetamorphicRelationSetHandler(driver);

        handler.instantiate(template, schema);
        assertEquals(4, forecast.potentialConstraints.size());
        assertTrue(status.potentialConstraints.isEmpty());

        EvaluationResults<SimpleDataSchema, Pair<DataObject, DataObject>> results = handler.evaluate(template, schema, data);
        Set<ConstraintResults<Pair<DataObject, DataObject>>> candidates = results.getPotentialConstraintResults().get(forecast);
        assertEquals(4, candidates.size());
        assertEquals(2, candidates.stream().filter(result -> result.numberOfValidDataEntries() == 1).count());
        assertEquals(2, candidates.stream().filter(ConstraintResults::foundCounterExample).count());
        for (ConstraintResults<Pair<DataObject, DataObject>> candidate : candidates) {
            assertEquals(data.getDataCollection(), candidate.foundCounterExample()
                    ? ((InOutputDataCollection) candidate.invalidConstraintData()).getDataCollection()
                    : ((InOutputDataCollection) candidate.validConstraintData()).getDataCollection());
        }
        assertEquals(DataObject.parseData("{request:{offset:1,step:2}}"),
                InOutputDataCollection.getInputData(data.getDataCollection().getFirst()));
        verify(driver).execute(transformedInput);
        verifyNoMoreInteractions(driver);

        handler.retain(template, schema, results);
        handler.retain(template, schema, results);
        assertTrue(forecast.potentialConstraints.isEmpty());
        assertEquals(2, forecast.constraints.size());
        assertFalse(forecast.constraints.contains(null));

        EvaluationResults<SimpleDataSchema, Pair<DataObject, DataObject>> confirmed = handler.evaluate(template, schema, data);
        assertEquals(2, confirmed.getConstraintResults().get(forecast).size());
        assertTrue(confirmed.getPotentialConstraintResults().isEmpty());
    }

    @Test
    void bindsPassThroughToEachCompatibleOutputAndRecordsMissingValues()
            throws IOException, ParseException, DriverException {
        MetamorphicRelationSetTemplate template = parse("""
                MRS Growth:
                    transformations: {
                        input + 1
                        input - 1
                    }
                    validations: {sourceOutput <= followUpOutput}
                """);
        InOutputDataCollection data = InOutputDataCollection.parseData(
                new Pair<>("{value:1}", "{x:2, result:5, status:'ok'}"),
                new Pair<>("{}", "{x:1, result:3, status:'ok'}"));
        InOutputDataSchema<SimpleDataSchema> schema = data.deriveSchema(null);
        DataSchemaEntry<SimpleDataSchema> x = schema.findDataSchemaEntry("output.x");
        DataSchemaEntry<SimpleDataSchema> result = schema.findDataSchemaEntry("output.result");
        DataSchemaEntry<SimpleDataSchema> status = schema.findDataSchemaEntry("output.status");
        SystemDriver driver = mock(SystemDriver.class);
        DataObject transformedInput = DataObject.parseData("{value:2.0}");
        when(driver.execute(transformedInput)).thenReturn(DataObject.parseData("{x:3, status:'ok'}"));
        MetamorphicRelationSetHandler handler = new MetamorphicRelationSetHandler(driver);

        handler.instantiate(template, schema);
        assertTrue(status.potentialConstraints.isEmpty());

        EvaluationResults<SimpleDataSchema, Pair<DataObject, DataObject>> results = handler.evaluate(template, schema, data);
        Set<ConstraintResults<Pair<DataObject, DataObject>>> xResults = results.getPotentialConstraintResults().get(x);
        assertEquals(2, xResults.size());
        assertTrue(xResults.stream().anyMatch(candidate -> candidate.numberOfValidDataEntries() == 1
                && candidate.numberOfInapplicableEntries() == 1));
        assertTrue(xResults.stream().anyMatch(candidate -> candidate.numberOfInapplicableEntries() == 2));
        Set<ConstraintResults<Pair<DataObject, DataObject>>> absentResults = results.getPotentialConstraintResults().get(result);
        assertEquals(2, absentResults.size());
        assertTrue(absentResults.stream().allMatch(candidate -> candidate.numberOfInapplicableEntries() == 2));
        verify(driver).execute(transformedInput);
        verify(driver).execute(DataObject.parseData("{value:0.0}"));
        verifyNoMoreInteractions(driver);
    }

    private static MetamorphicRelationSetTemplate parse(String source) throws IOException, ParseException {
        ConstraintDslScanner scanner = new ConstraintDslScanner(new StringReader(source));
        return new ConstraintDslParser(scanner).parse().getConstraints(MetamorphicRelationSetTemplate.class).getFirst();
    }
}
