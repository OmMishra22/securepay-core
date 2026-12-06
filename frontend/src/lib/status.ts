export type Tone = 'ok' | 'wait' | 'bad' | 'neutral';

const LABELS: Record<string, { label: string; tone: Tone; settled: boolean }> = {
  COMPLETED: { label: 'Completed', tone: 'ok', settled: true },
  INITIATED: { label: 'Processing', tone: 'wait', settled: false },
  POSTING: { label: 'Processing', tone: 'wait', settled: false },
  FAILED: { label: 'Failed', tone: 'bad', settled: true },
  REVERSED: { label: 'Reversed', tone: 'neutral', settled: true },
  COMPENSATION_PENDING: { label: 'Reversal in progress', tone: 'wait', settled: false },
  COMPENSATING: { label: 'Reversal in progress', tone: 'wait', settled: false },
  MANUAL_REVIEW: { label: 'Under review', tone: 'wait', settled: false },
};

export function describeStatus(state: string) {
  return LABELS[state] ?? { label: state, tone: 'neutral' as Tone, settled: true };
}

/** True while money may still move or the outcome is still being confirmed. */
export const isInFlight = (state: string) => !describeStatus(state).settled;
