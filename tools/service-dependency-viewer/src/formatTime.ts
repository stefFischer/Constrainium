const timeNumber = new Intl.NumberFormat(undefined, { maximumFractionDigits: 3 });

export function formatTime(nanos: number) {
  const magnitude = Math.abs(nanos);
  if (magnitude >= 1e9) return `${timeNumber.format(nanos / 1e9)} s`;
  if (magnitude >= 1e6) return `${timeNumber.format(nanos / 1e6)} ms`;
  if (magnitude >= 1e3) return `${timeNumber.format(nanos / 1e3)} µs`;
  return `${timeNumber.format(nanos)} ns`;
}
