import { formatTime } from '../formatTime';

interface TimingEnvelope {
  latestStart: number;
  earliestEnd: number;
  latestEnd: number;
}

export interface TimelinePlotRow {
  id: string;
  label: string;
  operation?: string;
  startNanos: number;
  durationNanos: number | null;
  depth?: number;
  edgeId?: string;
  estimated?: boolean;
  envelope?: TimingEnvelope;
}

interface Props {
  label: string;
  rowHeading: string;
  rows: TimelinePlotRow[];
  selectedEdge?: string | null;
  onSelect?: (edgeId: string) => void;
  compact?: boolean;
}

const divisions = [0, 25, 50, 75, 100];

function endOf(row: TimelinePlotRow) {
  return row.envelope?.latestEnd ?? (row.startNanos + (row.durationNanos ?? 0));
}

export function TimelinePlot({ label, rowHeading, rows, selectedEdge, onSelect, compact = false }: Props) {
  let start = 0;
  let end = 0;
  for (const row of rows) {
    start = Math.min(start, row.startNanos);
    end = Math.max(end, endOf(row));
  }
  const span = end - start || 1;
  const ticks = end === start ? [0] : compact ? [0, 100] : divisions;
  const positionOf = (nanos: number) => (nanos - start) / span * 100;

  return <div className={`trace-chart${compact ? ' trace-chart-compact' : ''}`} role="region" aria-label={label} tabIndex={0}>
    <div className="trace-chart-content">
      <div className="trace-axis">
        <span className="trace-axis-heading">{rowHeading}</span>
        <div className="trace-ticks">
          {ticks.map(position => <span key={position} style={{ left: `${position}%` }}>
            {formatTime(start + span * position / 100)}
          </span>)}
        </div>
        {compact && <span className="trace-compact-duration">Duration</span>}
      </div>
      {rows.map(row => {
        const { edgeId, envelope } = row;
        const left = positionOf(row.startNanos);
        const right = positionOf(endOf(row));
        const alignment = right <= 82 ? 'after' : left >= 18 ? 'before' : 'inside';
        const annotation = alignment === 'before' ? left : right;
        const duration = row.durationNanos === null ? 'Untimed' : formatTime(row.durationNanos);
        const untimed = row.durationNanos === null && !envelope;
        const timing = envelope
          ? `start range ${formatTime(row.startNanos)} to ${formatTime(envelope.latestStart)}, end bounds ${formatTime(envelope.earliestEnd)} to ${formatTime(envelope.latestEnd)}`
          : untimed ? 'entry edge, timing unavailable' : `start ${formatTime(row.startNanos)}, duration ${duration}`;
        const description = `${row.label}, ${timing}${row.estimated ? ', estimated placement' : ''}${row.operation ? `, ${row.operation}` : ''}`;
        const contents = <>
          <span className="trace-call-label" style={{ paddingInlineStart: Math.min(row.depth ?? 0, 6) * 12 }}>
            <span>{row.label}</span>
            {row.operation && <code title={row.operation}>{row.operation}</code>}
          </span>
          <span className="trace-track" data-envelope={envelope ? true : undefined} aria-hidden="true">
            {start < 0 && <span className="trace-zero" style={{ left: `${-start / span * 100}%` }}/>}
            {envelope && <>
              <span className="trace-start-whisker" style={{ left: `${left}%`, width: `${positionOf(envelope.latestStart) - left}%` }}/>
              <span className="trace-end-whisker" style={{ left: `${positionOf(envelope.earliestEnd)}%`, width: `${right - positionOf(envelope.earliestEnd)}%` }}/>
            </>}
            {untimed
              ? <span className="trace-untimed-marker" style={{ left: `${left}%` }}/>
              : <span className={`trace-bar${envelope ? ' trace-envelope' : ''}`} data-estimated={row.estimated || undefined}
                  style={{ left: `${left}%`, width: `${right - left}%` }}/>}
            {!compact && !envelope && <span className="trace-annotation" data-align={alignment} style={{ left: `${annotation}%` }}>{duration}</span>}
          </span>
          {compact && <span className="trace-compact-duration" aria-hidden="true">{duration}</span>}
        </>;
        return edgeId === undefined || !onSelect
          ? <div key={row.id} className="trace-row" role="img" aria-label={description}
              title={row.durationNanos === null ? description : `${description} (${row.startNanos} ns start, ${row.durationNanos} ns duration)`}>{contents}</div>
          : <button key={row.id} className="trace-row" data-selected={edgeId === selectedEdge} aria-label={description}
              onClick={() => onSelect(edgeId)} title={`${description} · ${edgeId}`}>
              {contents}
            </button>;
      })}
    </div>
  </div>;
}
