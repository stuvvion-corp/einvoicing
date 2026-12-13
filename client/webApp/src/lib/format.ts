/** Montos BigDecimal del backend (número o texto). Moneda por defecto USD (curso legal en Ecuador). */
export function money(amount: number | string | null | undefined, currency = 'USD'): string {
  if (amount === null || amount === undefined || amount === '') return '—';
  const n = typeof amount === 'number' ? amount : Number(amount);
  if (Number.isNaN(n)) return String(amount);
  try {
    return new Intl.NumberFormat('es-EC', { style: 'currency', currency }).format(n);
  } catch {
    return `${n.toFixed(2)} ${currency}`;
  }
}

export function dateTime(iso?: string | null): string {
  if (!iso) return '—';
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleString('es-EC', { dateStyle: 'medium', timeStyle: 'short' });
}

/** Fechas AAAA-MM-DD son fechas civiles: se interpretan en hora local (no UTC) para no correr el día. */
export function date(iso?: string | null): string {
  if (!iso) return '—';
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso);
  const d = m ? new Date(Number(m[1]), Number(m[2]) - 1, Number(m[3])) : new Date(iso);
  return Number.isNaN(d.getTime()) ? iso : d.toLocaleDateString('es-EC', { dateStyle: 'medium' });
}

/** Fecha civil local en AAAA-MM-DD, desplazada `offsetDays`. */
export function localDate(offsetDays = 0): string {
  const d = new Date();
  d.setDate(d.getDate() + offsetDays);
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

export function currentPeriod(): string {
  return localDate().slice(0, 7);
}

export function minutes(m: number): string {
  return `${Math.floor(m / 60)} h ${String(m % 60).padStart(2, '0')} min`;
}

/** Clave de idempotencia por intento de operación (se conserva entre reintentos del mismo formulario). */
export function newIdempotencyKey(): string {
  return crypto.randomUUID();
}
