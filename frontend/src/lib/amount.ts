/** Accepts "12", "12.5", "12.50" up to 999,999.99; anything else is rejected so no rounding ever happens silently. */
export function parseAmount(input: string): number | null {
  const v = input.trim();
  if (!/^\d{1,6}(\.\d{1,2})?$/.test(v)) return null;
  const n = Number(v);
  return n >= 0.01 && n <= 999999.99 ? n : null;
}

export function newIdempotencyKey(): string {
  const c = globalThis.crypto as Crypto | undefined;
  const id = c?.randomUUID ? c.randomUUID() : `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
  return `web-${id}`;
}
