import { useEffect, useRef, useState, type ReactNode } from 'react';

interface Props {
  title: string;
  children: ReactNode;
  confirmLabel: string;
  /** Shown on the confirm button while the request runs. The dialog stays open and cannot be cancelled meanwhile. */
  busyLabel?: string;
  danger?: boolean;
  busy?: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}

/**
 * A native modal dialog. The browser traps focus inside it and Escape asks to cancel. Focus starts on Cancel so a stray
 * Enter never confirms, and goes back to the element that opened the dialog when it closes.
 */
export function Confirm({ title, children, confirmLabel, busyLabel, danger, busy, onConfirm, onCancel }: Props) {
  const dialog = useRef<HTMLDialogElement>(null);
  const cancel = useRef<HTMLButtonElement>(null);
  const [opener] = useState(() => document.activeElement as HTMLElement | null);

  useEffect(() => {
    const d = dialog.current;
    if (d && !d.open) d.showModal();
    cancel.current?.focus();
    return () => {
      if (d?.open) d.close();
      if (opener && opener.isConnected) opener.focus();
    };
  }, [opener]);

  return (
    <dialog ref={dialog} role="alertdialog" aria-labelledby="confirm-title" aria-describedby="confirm-body" className="dialog"
            onCancel={(e) => {
              e.preventDefault();
              if (!busy) onCancel();
            }}>
      <h2 id="confirm-title">{title}</h2>
      <div id="confirm-body">{children}</div>
      <div className="actions">
        <button type="button" ref={cancel} disabled={busy} onClick={onCancel}>Cancel</button>
        <button type="button" className={danger ? 'danger' : 'primary'} disabled={busy} onClick={onConfirm}>
          {busy && busyLabel ? busyLabel : confirmLabel}
        </button>
      </div>
    </dialog>
  );
}
