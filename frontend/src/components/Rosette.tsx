import { useMemo } from 'react';

/**
 * Guilloche rosette, the interlaced-curve pattern used on banknotes and cheques.
 * Each ring is a hypotrochoid; slightly different pen offsets give the woven look.
 */
function ring(R: number, r: number, d: number, rotate: number, points: number): string {
  const k = (R - r) / r;
  const turns = r / gcd(R, r);
  const scale = 92 / (R - r + d);
  let path = '';
  for (let i = 0; i <= points; i++) {
    const t = (i / points) * Math.PI * 2 * turns + rotate;
    const x = ((R - r) * Math.cos(t) + d * Math.cos(k * t)) * scale;
    const y = ((R - r) * Math.sin(t) - d * Math.sin(k * t)) * scale;
    path += `${i ? 'L' : 'M'}${(100 + x).toFixed(2)} ${(100 + y).toFixed(2)}`;
  }
  return path;
}
const gcd = (a: number, b: number): number => (b ? gcd(b, a % b) : a);

export function Rosette({ className = '', rings = 8, spin = false }: { className?: string; rings?: number; spin?: boolean }) {
  const paths = useMemo(
    () => Array.from({ length: rings }, (_, i) => ring(84, 12, 14 + i * 2.6, (i * Math.PI) / (rings * 3.5), 900)),
    [rings],
  );
  return (
    <svg className={`rosette ${spin ? 'spin' : ''} ${className}`} viewBox="0 0 200 200" aria-hidden="true" focusable="false">
      <g fill="none" stroke="currentColor" strokeWidth="0.35" strokeLinejoin="round">
        {paths.map((d, i) => (
          <path key={i} d={d} pathLength={1} style={{ ['--i' as string]: i }} />
        ))}
      </g>
      <circle cx="100" cy="100" r="7" fill="none" stroke="currentColor" strokeWidth="0.6" />
    </svg>
  );
}
