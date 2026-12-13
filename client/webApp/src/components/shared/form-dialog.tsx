import { useState, type FormEvent, type ReactNode } from 'react';
import { Button } from '@/components/ui/button';
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Alert } from '@/components/ui/alert';
import { errorMessage } from '@/lib/api';

type Props = {
  open: boolean; onOpenChange: (o: boolean) => void; title: string; description?: string;
  submitLabel: string; canSubmit?: boolean; onSubmit: () => Promise<unknown>; children: ReactNode;
};

/** Diálogo con formulario: errores del backend visibles y envío único. */
export function FormDialog({ open, onOpenChange, title, description, submitLabel, canSubmit = true, onSubmit, children }: Props) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (busy || !canSubmit) return;
    setBusy(true); setError(null);
    try { await onSubmit(); onOpenChange(false); }
    catch (err) { setError(errorMessage(err)); }
    finally { setBusy(false); }
  };

  return (
    <Dialog open={open} onOpenChange={(o) => { if (!busy) { setError(null); onOpenChange(o); } }}>
      <DialogContent>
        <form onSubmit={submit} className="grid gap-4">
          <DialogHeader><DialogTitle>{title}</DialogTitle>{description && <DialogDescription>{description}</DialogDescription>}</DialogHeader>
          {children}
          {error && <Alert variant="destructive">{error}</Alert>}
          <DialogFooter>
            <Button type="button" variant="outline" disabled={busy} onClick={() => onOpenChange(false)}>Cancelar</Button>
            <Button type="submit" disabled={busy || !canSubmit}>{busy ? 'Guardando…' : submitLabel}</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

export function Field({ label, children }: { label: string; children: ReactNode }) {
  return <div className="grid gap-1.5"><span className="text-sm font-medium">{label}</span>{children}</div>;
}
