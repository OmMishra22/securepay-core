const inr = new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', minimumFractionDigits: 2 });

export const formatMoney = (value: number | string | null | undefined) =>
  value === null || value === undefined || value === '' ? '—' : inr.format(Number(value));

/** Amounts use tabular lining figures; `total` applies the accounting double underline. */
export function Money({ value, total = false }: { value: number | string | null | undefined; total?: boolean }) {
  const n = Number(value);
  const cls = ['money', total ? 'money-total' : '', n < 0 ? 'money-debit' : ''].filter(Boolean).join(' ');
  return <span className={cls}>{formatMoney(value)}</span>;
}
