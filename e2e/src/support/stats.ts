/** Nearest-rank percentile (p in 1..100) of an ascending-sorted sample. NaN for an empty sample. */
export function percentile(
  sortedAscending: readonly number[],
  p: number,
): number {
  if (sortedAscending.length === 0) return Number.NaN;
  const rank = Math.ceil((p / 100) * sortedAscending.length);
  return (
    sortedAscending[Math.min(Math.max(rank, 1), sortedAscending.length) - 1] ??
    Number.NaN
  );
}
