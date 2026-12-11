import { useMemo, useState } from 'react';
import type { Edge } from '../model';

const timeNumber = new Intl.NumberFormat(undefined, { maximumFractionDigits: 3 });

function formatTime(nanos: number) {
  const magnitude = Math.abs(nanos);
  if (magnitude >= 1e9) return `${timeNumber.format(nanos / 1e9)} s`;
  if (magnitude >= 1e6) return `${timeNumber.format(nanos / 1e6)} ms`;
  if (magnitude >= 1e3) return `${timeNumber.format(nanos / 1e3)} µs`;
  return `${timeNumber.format(nanos)} ns`;
}

export function EdgeTiming({ timingsByTraceId }: Pick<Edge, 'timingsByTraceId'>) {
  const [traceIndex, setTraceIndex] = useState(0);
  const [expanded, setExpanded] = useState(false);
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
      <details onToggle={event => setExpanded(event.currentTarget.open)}>
        <summary>Observations ({count})</summary>
        {expanded && <table>
          <caption className="visually-hidden">Timing observations</caption>
          <thead>
            <tr>
              <th scope="col">Trace ID</th>
              <th scope="col">Start offset from caller start</th>
              <th scope="col">Duration</th>
            </tr>
          </thead>
          {selectedGroups.map(([id, timings]) => <tbody key={id}>
            {timings.map((timing, index) => <tr key={index}>
              <td>{id || '(Empty trace ID)'}</td>
              <td title={`${timing.delayFromCallerStartNanos} ns`}>{formatTime(timing.delayFromCallerStartNanos)}</td>
              <td title={`${timing.durationNanos} ns`}>{formatTime(timing.durationNanos)}</td>
            </tr>)}
          </tbody>)}
        </table>}
      </details>
    </>}
  </section>;
}
