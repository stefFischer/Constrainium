import { act } from 'react';
import { createRoot } from 'react-dom/client';
import { expect, it, vi } from 'vitest';
import sample from '../public/sample.json';
import { TraceTimeline } from '../src/components/TraceTimeline';
import { parseExport } from '../src/data/adapter';
import { reconstructTrace, type TimedEdge } from '../src/data/reconstructTrace';

it('selects a waterfall edge without closing and dismisses on a backdrop click', () => {
  const model = parseExport(JSON.stringify(sample));
  const eventEdge = model.edges.find(edge => edge.target === 'events' && edge.type === 'asynchronous-call')!;
  const container = document.createElement('div');
  const root = createRoot(container);
  const onSelect = vi.fn();
  document.body.append(container);
  vi.stubGlobal('IS_REACT_ACT_ENVIRONMENT', true);

  try {
    act(() => root.render(<TraceTimeline model={model} selectedEdge={null} onSelect={onSelect}/>));
    const dialog = container.querySelector('dialog')!;
    dialog.showModal = () => { dialog.open = true; };
    dialog.close = () => { dialog.open = false; dialog.dispatchEvent(new Event('close')); };
    dialog.getBoundingClientRect = () => new DOMRect(20, 20, 200, 100);
    act(() => container.querySelector('button')!.click());

    expect(dialog.querySelectorAll('select')).toHaveLength(1);
    const plot = dialog.querySelector('[aria-label="Reconstructed call waterfall"]')!;
    expect(plot.querySelectorAll('button.trace-row')).toHaveLength(4);
    expect(plot.querySelectorAll('.trace-start-whisker')).toHaveLength(3);
    expect(plot.querySelectorAll('.trace-end-whisker')).toHaveLength(3);
    const database = [...plot.querySelectorAll('button.trace-row')].find(row => row.textContent?.includes('Orders Database'))!;
    expect(database.querySelector('.trace-call-label code')?.textContent).toBe('SELECT id FROM orders WHERE id = ?');
    expect(database.title).toContain('SELECT id FROM orders WHERE id = ?');
    const inventory = [...plot.querySelectorAll('button.trace-row')].find(row => row.textContent?.includes('Inventory'))!;
    expect(inventory.querySelector('.trace-call-label code')).toBeNull();
    expect(inventory.getAttribute('aria-label')).toContain('start range 12 ms to 80 ms, end bounds 31 ms to 140 ms');
    const envelope = inventory.querySelector<HTMLSpanElement>('.trace-envelope')!;
    const startWhisker = inventory.querySelector<HTMLSpanElement>('.trace-start-whisker')!;
    const endWhisker = inventory.querySelector<HTMLSpanElement>('.trace-end-whisker')!;
    expect(parseFloat(envelope.style.left)).toBeCloseTo(12 / 140 * 100);
    expect(parseFloat(envelope.style.width)).toBeCloseTo(128 / 140 * 100);
    expect(parseFloat(startWhisker.style.width)).toBeCloseTo(68 / 140 * 100);
    expect(parseFloat(endWhisker.style.left)).toBeCloseTo(31 / 140 * 100);
    expect(parseFloat(endWhisker.style.width)).toBeCloseTo(109 / 140 * 100);
    const trace = dialog.querySelector('select')!;
    act(() => {
      trace.value = 'trace-cycle-002';
      trace.dispatchEvent(new Event('change', { bubbles: true }));
    });
    const bars = plot.querySelectorAll('button.trace-row');
    expect([...bars].map(button => button.getAttribute('aria-label'))).toEqual([
      expect.stringContaining('start 3 ms, duration 32 ms'),
      expect.stringContaining('start 22 ms, duration 6 ms'),
    ]);
    act(() => bars[1].querySelector<HTMLSpanElement>('.trace-bar')!.click());
    expect(onSelect).toHaveBeenCalledExactlyOnceWith(eventEdge.id);
    expect(dialog.open).toBe(true);

    function clickDialog(down: number, up: number) {
      act(() => {
        dialog.dispatchEvent(new MouseEvent('pointerdown', { bubbles: true, clientX: down, clientY: down }));
        dialog.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: up, clientY: up }));
      });
    }
    clickDialog(40, 40);
    expect(dialog.open).toBe(true);
    clickDialog(40, 5);
    expect(dialog.open).toBe(true);
    clickDialog(5, 5);
    expect(dialog.open).toBe(false);

    const rootEdge = model.edges.find(edge => edge.source === 'gateway' && edge.target === 'orders')!;
    const edges = model.edges.map(edge => edge === rootEdge ? { ...edge, timingsByTraceId: new Map() } : edge);
    act(() => root.render(<TraceTimeline model={{ ...model, edges }} selectedEdge={null} onSelect={onSelect}/>));
    act(() => container.querySelector('button')!.click());

    const untimed = dialog.querySelector<HTMLSpanElement>('.trace-untimed-marker')!;
    const entryRow = untimed.closest('button')!;
    expect(entryRow).toBe(dialog.querySelector('button.trace-row'));
    expect(entryRow.textContent).toContain('Untimed');
    expect(dialog.querySelector('button.trace-row .trace-bar')).toBeTruthy();
    act(() => untimed.click());
    expect(onSelect).toHaveBeenLastCalledWith(rootEdge.id);
    expect(dialog.open).toBe(true);
  } finally {
    act(() => root.unmount());
    container.remove();
    vi.unstubAllGlobals();
  }
});

it('uses the earliest reachable caller, preserves repeated calls, and terminates on cycles', () => {
  function timedEdge(source: string, target: string, delays: number[]): TimedEdge {
    return {
      edge: { id: `${source}-${target}`, source, target, type: 'synchronous-call', schemas: [], timingsByTraceId: new Map() },
      timings: delays.map(delayFromCallerStartNanos => ({ delayFromCallerStartNanos, durationNanos: 5 })),
    };
  }
  const timings = [
    timedEdge('A', 'B', [30, 10]), timedEdge('A', 'C', [20]),
    timedEdge('B', 'D', [40]), timedEdge('C', 'D', [2]), timedEdge('D', 'B', [2]),
    timedEdge('E', 'F', [40]), timedEdge('G', 'H', [-2]), timedEdge('I', 'J', [6]),
  ];
  const edges = [...timings.map(item => item.edge), timedEdge('A', 'D', []).edge, timedEdge('A', 'I', []).edge];
  const { calls, untimedRoots, repeatedCaller } = reconstructTrace(['A', 'G'], timings, edges);
  expect(calls.map(call => [call.edge.id, call.startNanos])).toEqual([
    ['G-H', -2], ['I-J', 6], ['A-B', 10], ['A-C', 20], ['C-D', 22], ['D-B', 24], ['A-B', 30], ['E-F', 40], ['B-D', 50],
  ]);
  expect(calls.filter(call => call.origin !== 'entry').map(call => [call.edge.id, call.origin])).toEqual([
    ['I-J', 'gap'], ['E-F', 'inferred'],
  ]);
  expect(untimedRoots.map(edge => edge.id)).toEqual(['A-I']);
  expect(repeatedCaller).toBe(true);
});
