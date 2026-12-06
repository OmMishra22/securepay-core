import { useEffect, useState } from 'react';
import { formatMoney } from './Money';

const calm = () => typeof matchMedia === 'undefined' || matchMedia('(prefers-reduced-motion: reduce)').matches;

/** Counts up to the real balance once on arrival; the true value is always what assistive tech reads. */
export function CountUp({ value }: { value: number }) {
  const [shown, setShown] = useState(calm() ? value : 0);
  useEffect(() => {
    if (calm()) { setShown(value); return; }
    const start = performance.now();
    let raf = 0;
    const tick = (now: number) => {
      const p = Math.min(1, (now - start) / 1100);
      setShown(value * (1 - Math.pow(1 - p, 3)));
      if (p < 1) raf = requestAnimationFrame(tick);
    };
    raf = requestAnimationFrame(tick);
    return () => cancelAnimationFrame(raf);
  }, [value]);
  return (
    <span className="money" aria-label={formatMoney(value)}>
      <span aria-hidden="true">{formatMoney(Math.round(shown * 100) / 100)}</span>
    </span>
  );
}
