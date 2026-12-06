export interface StatementLine {
  entryId: number;
  journalId: number;
  reference: string;
  type: string;
  description: string | null;
  direction: 'CREDIT' | 'DEBIT';
  amount: number;
  createdAt: string;
}

/** Plain-language title for a ledger entry as the customer sees it on their own account. */
export function describeLine(l: StatementLine): { title: string; credit: boolean } {
  const credit = l.direction === 'CREDIT';
  const type = l.type.toUpperCase();
  if (type.includes('REVERS')) return { title: credit ? 'Reversal credited' : 'Reversal debited', credit };
  if (type === 'DEPOSIT') return { title: 'Funds added', credit };
  return { title: credit ? 'Payment received' : 'Payment sent', credit };
}
