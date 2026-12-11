import { useId, useMemo, useRef, useState, type MouseEvent } from 'react';
import type { Edge, Model } from '../model';
import { reconstructTrace, summarizeTraceCalls, type TimedEdge } from '../data/reconstructTrace';
import { TimelinePlot } from './TimelinePlot';

interface Props {
  model: Model;
  selectedEdge: string | null;
  onSelect: (edgeId: string) => void;
}

function isBackdrop(event: MouseEvent<HTMLDialogElement>) {
  if (event.target !== event.currentTarget) return false;
  const { left, right, top, bottom } = event.currentTarget.getBoundingClientRect();
  return event.clientX < left || event.clientX >= right || event.clientY < top || event.clientY >= bottom;
}

export function TraceTimeline({ model, selectedEdge, onSelect }: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const pointerDownOnBackdrop = useRef(false);
  const titleId = useId();
  const [open, setOpen] = useState(false);
  const [traceId, setTraceId] = useState<string>();
  const traces = useMemo(() => {
    const groups = new Map<string, TimedEdge[]>();
    for (const edge of model.edges) {
      for (const [id, timings] of edge.timingsByTraceId) {
        if (!timings.length) continue;
        const group = groups.get(id);
        if (group) group.push({ edge, timings });
        else groups.set(id, [{ edge, timings }]);
      }
    }
    return groups;
  }, [model.edges]);
  const activeTrace = traceId !== undefined && traces.has(traceId) ? traceId : traces.keys().next().value;
  const timedEdges = activeTrace === undefined ? undefined : traces.get(activeTrace);

  return <>
    <button aria-haspopup="dialog" disabled={model.services.length === 0} onClick={() => {
      dialog.current?.showModal();
      setOpen(true);
    }}>Trace timeline</button>
    <dialog ref={dialog} className="trace-dialog" aria-labelledby={titleId} onClose={() => setOpen(false)}
      onPointerDown={event => { pointerDownOnBackdrop.current = isBackdrop(event); }}
      onClick={event => {
        if (pointerDownOnBackdrop.current && isBackdrop(event)) event.currentTarget.close();
        pointerDownOnBackdrop.current = false;
      }}>
      <div className="trace-dialog-heading">
        <h2 id={titleId}>Trace timeline</h2>
        <button onClick={() => dialog.current?.close()} aria-label="Close trace timeline">Close</button>
      </div>
      {open && (timedEdges ? <>
        <label className="trace-selector">Trace ID
          <select value={activeTrace} onChange={event => setTraceId(event.target.value)}>
            {[...traces.keys()].map(id => <option key={id} value={id}>{id || '(Empty trace ID)'}</option>)}
          </select>
        </label>
        <ReconstructedWaterfall timedEdges={timedEdges} model={model} selectedEdge={selectedEdge} onSelect={onSelect}/>
      </> : <p className="muted">This export contains no recorded call timings.</p>)}
    </dialog>
  </>;
}

function ReconstructedWaterfall({ timedEdges, model, selectedEdge, onSelect }: Props & { timedEdges: TimedEdge[] }) {
  const { edges, untimedRoots, repeatedCaller } = useMemo(() => {
    const result = reconstructTrace(model.entryNodes, timedEdges, model.edges);
    return { edges: summarizeTraceCalls(result.calls), untimedRoots: result.untimedRoots, repeatedCaller: result.repeatedCaller };
  }, [model.entryNodes, model.edges, timedEdges]);
  if (!edges.length) return <p className="muted">This trace has no recorded call timings.</p>;

  const names = new Map(model.services.map(service => [service.id, service.name || service.id]));
  function edgeLabel(edge: Edge) {
    return {
      id: edge.id,
      edgeId: edge.id,
      label: `${names.get(edge.source)} → ${names.get(edge.target)}`,
      operation: edge.type === 'database-query' ? edge.query?.trim() : undefined,
    };
  }
  const hasGaps = edges.some(edge => edge.origin === 'gap');
  const hasInferredStarts = edges.some(edge => edge.origin === 'inferred');
  const rows = [
    ...untimedRoots.map(edge => ({
      ...edgeLabel(edge),
      startNanos: 0, durationNanos: null,
    })),
    ...edges.map(({ edge, earliestStart, latestStart, minDuration, maxDuration, depth, origin, count }) => ({
      ...edgeLabel(edge),
      startNanos: earliestStart, durationNanos: count === 1 ? minDuration : null,
      depth, estimated: origin !== 'entry',
      envelope: count > 1 ? {
        latestStart, earliestEnd: earliestStart + minDuration, latestEnd: latestStart + maxDuration,
      } : undefined,
    })),
  ];
  return <>
    {edges.some(edge => edge.count > 1) && <p className="trace-axis-caption">Start range above the bar · End bounds below</p>}
    {hasGaps && <p className="trace-axis-caption">Untimed links add zero to the plotted offset. Striped bars show calls with estimated start times.</p>}
    {hasInferredStarts && <p className="trace-axis-caption">Timed paths without an entry connection start at their first recorded caller. Their striped bars use an independent zero.</p>}
    {repeatedCaller && <p className="trace-axis-caption">When a caller is reached more than once, its outgoing observations are placed at the first visit reached by the traversal.</p>}
    <TimelinePlot label="Reconstructed call waterfall" rowHeading="Caller → Callee"
      rows={rows} selectedEdge={selectedEdge} onSelect={onSelect}/>
  </>;
}

