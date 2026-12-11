package at.sfischer.traces.otel.clustering;

import at.sfischer.constraints.data.DataObject;
import at.sfischer.constraints.data.InOutputDataCollection;
import at.sfischer.traces.otel.Attribute;
import at.sfischer.traces.otel.SpanTiming;
import at.sfischer.traces.otel.TraceNode;
import at.sfischer.traces.otel.abstraction.AbstractSpan;
import at.sfischer.traces.otel.dataextraction.SpanData;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Optional;

public class ClusteredAbstractSpan extends TraceNode<ClusteredAbstractSpan> {

    private final List<SpanData> spanData;
    private final List<Optional<RelativeTiming>> relativeTimings = new ArrayList<>();

    public ClusteredAbstractSpan(AbstractSpan baseSpan) {
        this(baseSpan, baseSpan.getTiming());
    }

    private ClusteredAbstractSpan(AbstractSpan baseSpan, SpanTiming rootTiming) {
        super(baseSpan.getName(), baseSpan.getKind());
        this.spanData = new LinkedList<>();
        this.spanData.add(baseSpan.getSpanData());
        relativeTimings.add(relativeTiming(baseSpan.getTiming(), rootTiming));
        putAttributes(baseSpan.getAttributes().clone());

        for (AbstractSpan child : baseSpan.getChildren()) {
            this.addChild(new ClusteredAbstractSpan(child, rootTiming));
        }
    }

    public void addSpan(AbstractSpan baseSpan) {
        checkStructure(baseSpan);
        addSpan(baseSpan, baseSpan.getTiming());
    }

    private void checkStructure(AbstractSpan baseSpan) {
        List<ClusteredAbstractSpan> clusteredChildren = getChildren();
        List<AbstractSpan> sourceChildren = baseSpan.getChildren();
        if (clusteredChildren.size() != sourceChildren.size()) {
            throw new IllegalArgumentException("Span must have the same children to be matched.");
        }

        for (int i = 0; i < clusteredChildren.size(); i++) {
            clusteredChildren.get(i).checkStructure(sourceChildren.get(i));
        }
    }

    private void addSpan(AbstractSpan baseSpan, SpanTiming rootTiming) {
        // Missing captures still occupy their original execution slot.
        this.spanData.add(baseSpan.getSpanData());
        relativeTimings.add(relativeTiming(baseSpan.getTiming(), rootTiming));
        List<ClusteredAbstractSpan> clusteredChildren = getChildren();
        List<AbstractSpan> sourceChildren = baseSpan.getChildren();
        for (int i = 0; i < clusteredChildren.size(); i++) {
            clusteredChildren.get(i).addSpan(sourceChildren.get(i), rootTiming);
        }
    }

    private static Optional<RelativeTiming> relativeTiming(SpanTiming timing, SpanTiming rootTiming) {
        if (timing == null || rootTiming == null || timing.unit() == null || rootTiming.unit() == null) {
            return Optional.empty();
        }
        var duration = timing.duration();
        if (duration.isEmpty()) {
            return Optional.empty();
        }

        try {
            Duration spanStart = Duration.of(timing.start(), timing.unit().toChronoUnit());
            Duration rootStart = Duration.of(rootTiming.start(), rootTiming.unit().toChronoUnit());
            long startOffsetNanos = spanStart.minus(rootStart).toNanos();
            long durationNanos = Math.multiplyExact(duration.getAsLong(), timing.unit().toNanos(1));
            return Optional.of(new RelativeTiming(startOffsetNanos, durationNanos));
        } catch (ArithmeticException overflow) {
            return Optional.empty();
        }
    }

    /** Relative timings in the order they were observed. */
    public List<RelativeTiming> getRelativeTimings() {
        return relativeTimings.stream().flatMap(Optional::stream).toList();
    }

    /** Timing for the execution at the given span data position. */
    public Optional<RelativeTiming> getRelativeTiming(int position) {
        return relativeTimings.get(position);
    }

    public List<SpanData> getSpanData() {
        return spanData;
    }

    public InOutputDataCollection getSpanDataCollection(){
        InOutputDataCollection data = new InOutputDataCollection();
        for (SpanData spanDatum : this.getSpanData()) {
            data.addDataEntry(
                    spanDatum != null && spanDatum.getInputData() != null ? spanDatum.getInputData() : new DataObject(),
                    spanDatum != null && spanDatum.getOutputData() != null ? spanDatum.getOutputData() : new DataObject()
            );
        }

        return data;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(kind);
        sb.append(" (");
        sb.append(name);
        sb.append(")");
        sb.append(": ");
        boolean first = true;
        for (Attribute<?> attribute : this.attributes.getAttributes()) {
            if(!first){
                sb.append("; ");
            }
            sb.append(attribute);
            first = false;
        }

        return sb.toString();
    }
}
