import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { expect, it, vi } from 'vitest';
import sample from '../public/sample.json';
import { EdgeDetails } from '../src/components/EdgeDetails';
import { parseExport } from '../src/data/adapter';
import { initialSelection } from '../src/state';

it('filters the selected edge’s summary and observations by trace and handles older edges', async () => {
  const timedEdge = sample.edges.find(edge => edge.kind === 'synchronous-call')!;
  const untimedEdge = sample.edges.find(edge => edge.id !== timedEdge.id)!;
  const timingsByTraceId = {
    'trace-a': [
      { delayFromCallerStartNanos: -12000000, durationNanos: 1000000 },
      { delayFromCallerStartNanos: 3000000, durationNanos: 5000000 },
    ],
    'trace-b': [{ delayFromCallerStartNanos: 42000000, durationNanos: 9000000 }],
  };
  const edges = sample.edges.map(edge => edge === timedEdge ? { ...edge, timingsByTraceId } : edge);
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
    expect(summaryValues()).toEqual(['3', '2', '5 ms', '9 ms']);
    expect(panel.querySelector('table')).toBeNull();

    await act(async () => {
      panel.querySelector('summary')!.click();
      await vi.waitFor(() => expect(panel.querySelector('details')?.open).toBe(true));
      await new Promise(resolve => setTimeout(resolve, 0));
    });
    expect(panel.querySelectorAll('tbody tr')).toHaveLength(3);
    expect(panel.querySelector('tbody')?.textContent).toContain('-12 ms');

    const selector = panel.querySelector('select')!;
    act(() => {
      selector.selectedIndex = 1;
      selector.dispatchEvent(new Event('change', { bubbles: true }));
    });
    expect(summaryValues()).toEqual(['2', '1', '3 ms', '5 ms']);
    expect(panel.querySelectorAll('tbody tr')).toHaveLength(2);
    expect(panel.querySelector('tbody')?.textContent).not.toContain('trace-b');

    expect(showEdge(untimedEdge.id).textContent).toContain('No timing recorded.');
    panel = showEdge(timedEdge.id);
    expect(summaryValues()).toEqual(['3', '2', '5 ms', '9 ms']);
    expect(panel.querySelector('table')).toBeNull();
  } finally {
    act(() => root.unmount());
    container.remove();
    vi.unstubAllGlobals();
  }
});
