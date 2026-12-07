import { useEffect, useRef, type ReactNode } from 'react';

/** Modal that must be acknowledged. Focus moves in, Escape or the button closes it, focus returns afterwards. */
export function Dialog({ title, tone = 'bad', children, onClose }: { title: string; tone?: 'bad' | 'wait'; children: ReactNode; onClose: () => void }) {
  const button = useRef<HTMLButtonElement>(null);
  useEffect(() => {
    const before = document.activeElement as HTMLElement | null;
    button.current?.focus();
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') onClose();
      if (e.key === 'Tab') { e.preventDefault(); button.current?.focus(); } // the only control is the close button
    };
    document.addEventListener('keydown', onKey);
    return () => { document.removeEventListener('keydown', onKey); before?.focus?.(); };
  }, [onClose]);
  return (
    <div className="scrim" onMouseDown={(e) => { if (e.target === e.currentTarget) onClose(); }}>
      <div className={`dialog ${tone}`} role="alertdialog" aria-modal="true" aria-labelledby="dlg-title" aria-describedby="dlg-body">
        <h2 id="dlg-title">{title}</h2>
        <div id="dlg-body">{children}</div>
        <div className="actions"><button ref={button} className="primary" onClick={onClose}>Got it</button></div>
      </div>
    </div>
  );
}
