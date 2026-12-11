package at.sfischer.traces.otel.abstraction;

import at.sfischer.traces.otel.Attribute;
import at.sfischer.traces.otel.SpanTiming;
import at.sfischer.traces.otel.TraceNode;
import at.sfischer.traces.otel.dataextraction.SpanData;

public class AbstractSpan extends TraceNode<AbstractSpan> {

    private boolean syntheticRoot;

    private SpanData spanData;
    private SpanTiming timing;

    public AbstractSpan(String name, String kind) {
        super(name, kind);
    }

    public SpanData getSpanData() {
        return spanData;
    }

    public void setSpanData(SpanData spanData) {
        this.spanData = spanData;
    }

    /** Timing of the retained source span, if present. */
    public SpanTiming getTiming() {
        return timing;
    }

    void setTiming(SpanTiming timing) {
        this.timing = timing;
    }

    public boolean isSyntheticRoot() {
        return syntheticRoot;
    }

    public void setSyntheticRoot(boolean syntheticRoot) {
        this.syntheticRoot = syntheticRoot;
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
