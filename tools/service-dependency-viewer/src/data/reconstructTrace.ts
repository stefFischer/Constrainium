import type { CallTiming, Edge } from '../model';

export interface TimedEdge { edge: Edge; timings: readonly CallTiming[] }
type TimingOrigin = 'entry' | 'gap' | 'inferred';

interface ReconstructedCall {
  edge: Edge;
  startNanos: number;
  durationNanos: number;
  depth: number;
  origin: TimingOrigin;
}

export function summarizeTraceCalls(calls: ReconstructedCall[]) {
  const byEdge = new Map<string, {
    edge: Edge; depth: number; origin: TimingOrigin; count: number;
    earliestStart: number; latestStart: number; minDuration: number; maxDuration: number;
  }>();
  for (const { edge, depth, origin, startNanos, durationNanos } of calls) {
    const summary = byEdge.get(edge.id);
    if (!summary) {
      byEdge.set(edge.id, { edge, depth, origin, count: 1,
        earliestStart: startNanos, latestStart: startNanos, minDuration: durationNanos, maxDuration: durationNanos });
      continue;
    }
    summary.count++;
    summary.earliestStart = Math.min(summary.earliestStart, startNanos);
    summary.latestStart = Math.max(summary.latestStart, startNanos);
    summary.minDuration = Math.min(summary.minDuration, durationNanos);
    summary.maxDuration = Math.max(summary.maxDuration, durationNanos);
  }
  return [...byEdge.values()].sort((a, b) => a.earliestStart - b.earliestStart);
}

interface Visit {
  caller: string;
  startNanos: number;
  depth: number;
  origin: TimingOrigin;
  order: number;
  rootEdge?: Edge;
}

function byVisit(a: Visit, b: Visit) {
  return Number(a.origin !== 'entry') - Number(b.origin !== 'entry') || a.startNanos - b.startNanos || a.order - b.order;
}

export function reconstructTrace(entryNodes: string[], timedEdges: TimedEdge[], edges: Edge[]) {
  const outgoing = new Map<string, TimedEdge[]>();
  const timedIds = new Set<string>();
  for (const timedEdge of timedEdges) {
    const { edge, timings } = timedEdge;
    if (edge.type === 'dependency' || timings.length === 0) continue;
    timedIds.add(edge.id);
    const siblings = outgoing.get(edge.source);
    if (siblings) siblings.push(timedEdge);
    else outgoing.set(edge.source, [timedEdge]);
  }
  const untimed = new Map<string, Map<string, Edge>>();
  for (const edge of edges) {
    if (edge.type === 'dependency' || timedIds.has(edge.id) || edge.timingsByTraceId.size > 0) continue;
    const targets = untimed.get(edge.source);
    if (!targets) untimed.set(edge.source, new Map([[edge.target, edge]]));
    else if (!targets.has(edge.target)) targets.set(edge.target, edge);
  }

  const calls: ReconstructedCall[] = [];
  const untimedRoots = new Map<string, Edge>();
  const pending: Visit[] = [];
  const entries = new Set(entryNodes);
  const expanded = new Set(entries);
  let repeatedCaller = false;
  let order = 0;

  function enqueue(caller: string, startNanos: number, depth: number, origin: TimingOrigin, rootEdge?: Edge) {
    if (!outgoing.has(caller) && (origin === 'inferred' || !untimed.has(caller))) return;
    const visit = { caller, startNanos, depth, origin, rootEdge, order: order++ };
    let index = pending.length;
    pending.push(visit);
    while (index > 0) {
      const parent = Math.floor((index - 1) / 2);
      if (byVisit(pending[parent], visit) <= 0) break;
      pending[index] = pending[parent];
      index = parent;
    }
    pending[index] = visit;
  }

  function takeNext() {
    const first = pending[0];
    const last = pending.pop()!;
    if (pending.length === 0) return first;
    let index = 0;
    while (index * 2 + 1 < pending.length) {
      let child = index * 2 + 1;
      if (child + 1 < pending.length && byVisit(pending[child + 1], pending[child]) < 0) child++;
      if (byVisit(last, pending[child]) <= 0) break;
      pending[index] = pending[child];
      index = child;
    }
    pending[index] = last;
    return first;
  }

  function expand(caller: string, startNanos: number, depth: number, origin: TimingOrigin, rootEdge?: Edge) {
    for (const { edge, timings } of outgoing.get(caller) ?? []) {
      if (rootEdge) untimedRoots.set(rootEdge.id, rootEdge);
      for (const timing of timings) {
        const callStart = startNanos + timing.delayFromCallerStartNanos;
        calls.push({ edge, depth, origin, startNanos: callStart, durationNanos: timing.durationNanos });
        enqueue(edge.target, callStart, depth + 1, origin, rootEdge);
      }
    }
    if (origin !== 'inferred') {
      for (const edge of untimed.get(caller)?.values() ?? []) {
        if (expanded.has(edge.target)) continue;
        const startsAtEntry = entries.has(caller);
        enqueue(edge.target, startNanos, depth + (startsAtEntry ? 1 : 0), 'gap', startsAtEntry ? edge : rootEdge);
      }
    }
  }

  function drain() {
    while (pending.length > 0) {
      const { caller, startNanos, depth, origin, rootEdge } = takeNext();
      if (expanded.has(caller)) {
        if (outgoing.has(caller)) repeatedCaller = true;
        continue;
      }
      // Per-edge arrays do not identify a parent invocation. Expand the first reached visit once.
      expanded.add(caller);
      expand(caller, startNanos, depth, origin, rootEdge);
    }
  }

  for (const entry of entries) expand(entry, 0, 0, 'entry');
  drain();

  // Give disconnected timed chains their own zero. Prefer callers with no incoming timed call.
  const remaining = [...outgoing.keys()].filter(caller => !expanded.has(caller));
  const incoming = new Set(remaining.flatMap(caller => outgoing.get(caller)!.map(({ edge }) => edge.target)));
  for (const caller of [...remaining.filter(id => !incoming.has(id)), ...remaining]) {
    if (expanded.has(caller)) continue;
    enqueue(caller, 0, 0, 'inferred');
    drain();
  }
  return { calls: calls.sort((a, b) => a.startNanos - b.startNanos), untimedRoots: [...untimedRoots.values()], repeatedCaller };
}
