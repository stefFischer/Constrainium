import { useMemo, useState } from 'react';
import type { Edge } from '../model';
import { formatTime } from '../formatTime';
import { TimelinePlot } from './TimelinePlot';

export function EdgeTiming({ timingsByTraceId }: Pick<Edge, 'timingsByTraceId'>) {
  const [traceIndex, setTraceIndex] = useState(0);
  const groups = useMemo(() => [...timingsByTraceId].filter(([, timings]) => timings.length > 0), [timingsByTraceId]);
  const selectedGroups = useMemo(() => traceIndex === 0 ? groups : groups.slice(traceIndex - 1, traceIndex), [groups, traceIndex]);
  const durations = useMemo(() => selectedGroups
    .flatMap(([, timings]) => timings.map(timing => timing.durationNanos))
    .sort((a, b) => a - b), [selectedGroups]);

  const count = durations.length;
  const lowerMiddle = durations[Math.floor((count - 1) / 2)] ?? 0;
  const upperMiddle = durations[Math.floor(count / 2)] ?? 0;
  const median = lowerMiddle + (upperMiddle - lowerMiddle) / 2;

  return <section className="edge-timing" aria-label="Timing">
    <h3>Timing</h3>
    {count === 0 ? <p className="muted">No timing recorded.</p> : <>
      <label className="timing-trace">Trace ID
        <select value={traceIndex} onChange={event => setTraceIndex(event.target.selectedIndex)}>
          <option value={0}>All trace IDs</option>
          {groups.map(([id], index) => <option key={id} value={index + 1}>{id || '(Empty trace ID)'}</option>)}
        </select>
      </label>
      <dl className="timing-summary">
        <div><dt>Observations</dt><dd>{count}</dd></div>
        <div><dt>Trace groups</dt><dd>{selectedGroups.length}</dd></div>
        <div><dt>Median duration</dt><dd>{formatTime(median)}</dd></div>
        <div><dt>Max duration</dt><dd>{formatTime(durations[count - 1])}</dd></div>
      </dl>
      <p className="trace-axis-caption">Start offsets are relative to each caller’s start.</p>
      <TimelinePlot compact label="Caller-relative timing observations" rowHeading="Observation"
        rows={selectedGroups.flatMap(([id, timings]) => timings.map((timing, index) => ({
          id: JSON.stringify([id, index]),
          label: `#${index + 1} · ${id || '(Empty trace ID)'}`,
          startNanos: timing.delayFromCallerStartNanos,
          durationNanos: timing.durationNanos,
        })))}/>
    </>}
  </section>;
}
