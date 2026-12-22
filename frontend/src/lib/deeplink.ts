import { useEffect } from 'react';
import { useSearchParams } from 'react-router-dom';

/** `?open=12&status=PENDING` from the staff bell: which request to open and which tab it lives on. */
export function useDeepLink(): { id: number | null; status: string | null } {
  const [p] = useSearchParams();
  const raw = Number(p.get('open'));
  return { id: Number.isInteger(raw) && raw > 0 ? raw : null, status: p.get('status') };
}

/** Scrolls the linked request into view once its list has loaded. */
export function useScrollTo(prefix: string, id: number | null, ready: boolean) {
  useEffect(() => {
    if (id !== null && ready) document.getElementById(`${prefix}-${id}`)?.scrollIntoView?.({ block: 'center' });
  }, [prefix, id, ready]);
}
