import type { ColumnDef } from '@tanstack/react-table';
import { Plus } from 'lucide-react';
import { useMemo, useState } from 'react';
import { ConfirmDialog } from '@/components/shared/confirm-dialog';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { NativeSelect } from '@/components/shared/native-select';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { Actions, Muted, NameCell } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { useApi } from '@/hooks/use-api';
import { api } from '@/lib/api';
import { money } from '@/lib/format';
import { DECIMAL, VAT_RATES } from '@/lib/invoicing';
import type { CatalogItem, Page } from '@/lib/invoicing-types';
import { Pager } from './pager';

const KINDS: Record<string, string> = { PRODUCT: 'Producto', SERVICE: 'Servicio' };
const EMPTY = { code: '', name: '', kind: 'PRODUCT', unitPrice: '', vatRate: 'FIFTEEN' };
const LIMIT = 25;

/** Catálogo de productos y servicios (`/catalog`). */
export default function Catalog() {
    const [q, setQ] = useState('');
    const [query, setQuery] = useState('');
    const [offset, setOffset] = useState(0);
    const page = useApi<Page<CatalogItem>>('api/v1/catalog', { q: query, limit: LIMIT, offset });
    const [editing, setEditing] = useState<CatalogItem | null>(null);
    const [open, setOpen] = useState(false);
    const [deleting, setDeleting] = useState<CatalogItem | null>(null);
    const [f, setF] = useState(EMPTY);

    const edit = (i: CatalogItem | null) => {
        setEditing(i);
        setF(i ? { code: i.code, name: i.name, kind: i.kind, unitPrice: String(i.unitPrice), vatRate: i.vatRate } : EMPTY);
        setOpen(true);
    };
    const columns = useMemo<ColumnDef<CatalogItem>[]>(() => [
        { id: 'n', header: 'Ítem', cell: ({ row }) => <NameCell title={row.original.name} subtitle={row.original.code} /> },
        { id: 'k', header: 'Tipo', cell: ({ row }) => <Muted>{KINDS[row.original.kind] ?? row.original.kind}</Muted> },
        { id: 'p', header: 'Precio', cell: ({ row }) => money(row.original.unitPrice) },
        { id: 'v', header: 'IVA', cell: ({ row }) => <Muted>{VAT_RATES[row.original.vatRate] ?? row.original.vatRate}</Muted> },
        { id: 'a', header: '', cell: ({ row }) => <Actions><Button size="sm" variant="outline" onClick={() => edit(row.original)}>Editar</Button><Button size="sm" variant="ghost" onClick={() => setDeleting(row.original)}>Eliminar</Button></Actions> },
    ], []);
    const valid = !!f.code.trim() && !!f.name.trim() && DECIMAL.test(f.unitPrice);

    return (
        <>
            <PageHeader title="Catálogo" description={page.data ? `${page.data.total} ítems` : undefined} actions={<Button onClick={() => edit(null)}><Plus />Nuevo ítem</Button>} />
            <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); setOffset(0); setQuery(q.trim()); }}><Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Código o nombre" /><Button type="submit">Buscar</Button></form>
            <QueryState loading={page.loading} error={page.error} onRetry={page.reload}><DataTable columns={columns} data={page.data?.items ?? []} emptyState="Sin ítems" /></QueryState>
            <Pager offset={offset} total={page.data?.total ?? 0} limit={LIMIT} onOffset={setOffset} />
            <FormDialog open={open} onOpenChange={setOpen} title={editing ? 'Editar ítem' : 'Nuevo ítem'} submitLabel="Guardar" canSubmit={valid}
                onSubmit={async () => {
                    // unitPrice como número JSON exacto (BigDecimal en el backend)
                    const body = { code: f.code.trim(), name: f.name.trim(), kind: f.kind, unitPrice: Number(f.unitPrice), vatRate: f.vatRate };
                    if (editing) await api.put(`api/v1/catalog/${encodeURIComponent(editing.id)}`, body); else await api.post('api/v1/catalog', body);
                    await page.reload();
                }}>
                <div className="grid grid-cols-2 gap-3">
                    <Field label="Código"><Input value={f.code} maxLength={25} onChange={(e) => setF({ ...f, code: e.target.value })} /></Field>
                    <Field label="Tipo"><NativeSelect value={f.kind} onChange={(e) => setF({ ...f, kind: e.target.value })}>{Object.entries(KINDS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
                    <div className="col-span-2"><Field label="Nombre"><Input value={f.name} maxLength={300} onChange={(e) => setF({ ...f, name: e.target.value })} /></Field></div>
                    <Field label="Precio unitario (sin IVA)"><Input inputMode="decimal" value={f.unitPrice} onChange={(e) => setF({ ...f, unitPrice: e.target.value.trim() })} /></Field>
                    <Field label="IVA"><NativeSelect value={f.vatRate} onChange={(e) => setF({ ...f, vatRate: e.target.value })}>{Object.entries(VAT_RATES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
                </div>
            </FormDialog>
            <ConfirmDialog open={!!deleting} onOpenChange={(o) => { if (!o) setDeleting(null); }} title="Eliminar ítem"
                description={`Se eliminará ${deleting?.name ?? ''} del catálogo.`} confirmLabel="Eliminar" destructive
                onConfirm={async () => { if (deleting) { await api.del(`api/v1/catalog/${encodeURIComponent(deleting.id)}`); await page.reload(); } }} />
        </>
    );
}
