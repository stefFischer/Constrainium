import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { expect, it, vi } from 'vitest';
import sample from '../public/sample.json';
import { EdgeDetails } from '../src/components/EdgeDetails';
import { parseExport } from '../src/data/adapter';
import { initialSelection } from '../src/state';

it('shows the timeline immediately, filters by trace, and handles edges without timings', () => {
  const timedEdge = sample.edges.find(edge => edge.kind === 'synchronous-call')!;
  const untimedEdge = sample.edges.find(edge => edge.id !== timedEdge.id)!;
  const timingsByTraceId = {
    'trace-a': [
      { delayFromCallerStartNanos: -12000000, durationNanos: 1000000 },
      { delayFromCallerStartNanos: 3000000, durationNanos: 5000000 },
    ],
    'trace-b': [{ delayFromCallerStartNanos: 42000000, durationNanos: 9000000 }],
  };
  const edges = sample.edges.map(edge => ({ ...edge, timingsByTraceId: edge === timedEdge ? timingsByTraceId : undefined }));
  const model = parseExport(JSON.stringify({ ...sample, edges }));
  const container = document.createElement('div');
  document.body.append(container);
  const root = createRoot(container);
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);

  function showEdge(edge: string) {
    act(() => root.render(<EdgeDetails model={model} selection={{ ...initialSelection, edge }} related={new Set()} onEdge={() => {}} onField={() => {}}/>));
    return container.querySelector('[aria-label="Timing"]')!;
  }

  try {
    let panel = showEdge(timedEdge.id);
    const summaryValues = () => [...panel.querySelectorAll('dd')].map(dd => dd.textContent);
    const timeline = () => panel.querySelector('[aria-label="Caller-relative timing observations"]');
    expect(summaryValues()).toEqual(['3', '2', '5 ms', '9 ms']);
    expect(panel.querySelector('details')).toBeNull();
    expect(timeline()?.querySelectorAll('.trace-bar')).toHaveLength(3);
    expect(timeline()?.querySelector('.trace-row')?.getAttribute('aria-label')).toContain('start -12 ms, duration 1 ms');
    expect(panel.querySelector('table')).toBeNull();

    const selector = panel.querySelector('select')!;
    act(() => {
      selector.selectedIndex = 1;
      selector.dispatchEvent(new Event('change', { bubbles: true }));
    });
    expect(summaryValues()).toEqual(['2', '1', '3 ms', '5 ms']);
    expect(timeline()?.querySelectorAll('.trace-bar')).toHaveLength(2);
    expect(timeline()?.textContent).not.toContain('trace-b');

    panel = showEdge(untimedEdge.id);
    expect(panel.textContent).toContain('No timing recorded.');
    expect(timeline()).toBeNull();
    panel = showEdge(timedEdge.id);
    expect(summaryValues()).toEqual(['3', '2', '5 ms', '9 ms']);
    expect(timeline()?.querySelectorAll('.trace-bar')).toHaveLength(3);
  } finally {
    act(() => root.unmount());
    container.remove();
    vi.unstubAllGlobals();
  }
});
