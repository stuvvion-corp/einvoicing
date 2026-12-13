import type { ColumnDef } from '@tanstack/react-table';
import { Download } from 'lucide-react';
import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Field } from '@/components/shared/form-dialog';
import { NativeSelect } from '@/components/shared/native-select';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Muted, NameCell } from '@/components/table/cells';
import { DataTable } from '@/components/table/datatable';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { useApi } from '@/hooks/use-api';
import { errorMessage, withQuery } from '@/lib/api';
import { dateTime, money } from '@/lib/format';
import { DOCUMENT_TYPES, STATE_LABELS, downloadText, fetchText } from '@/lib/invoicing';
import type { DocumentRow, DocumentSearchPage } from '@/lib/invoicing-types';

const LIMIT = 25;
type Filter = { q: string; state: string; type: string; from: string; to: string };
const EMPTY: Filter = { q: '', state: '', type: '', from: '', to: '' };

/** Comprobantes: búsqueda con filtros, paginación y exportación CSV (`/documents/export`). */
export default function Documents() {
    const navigate = useNavigate();
    const [draft, setDraft] = useState<Filter>(EMPTY);
    const [filter, setFilter] = useState<Filter>(EMPTY);
    const [offset, setOffset] = useState(0);
    const [exportError, setExportError] = useState<string | null>(null);
    const query = { q: filter.q.trim(), state: filter.state, type: filter.type, from: filter.from, to: filter.to };
    const page = useApi<DocumentSearchPage>('api/v1/documents/search', { ...query, limit: LIMIT, offset });

    const columns = useMemo<ColumnDef<DocumentRow>[]>(() => [
        { id: 'n', header: 'Comprobante', cell: ({ row }) => <NameCell title={`${DOCUMENT_TYPES[row.original.documentType] ?? row.original.documentType} ${row.original.number}`} subtitle={row.original.accessKey} /> },
        { id: 'b', header: 'Cliente', cell: ({ row }) => <NameCell title={row.original.buyerName} subtitle={row.original.buyerId} /> },
        { id: 't', header: 'Total', cell: ({ row }) => money(row.original.total) },
        { id: 'd', header: 'Creado', cell: ({ row }) => <Muted>{dateTime(row.original.createdAt)}</Muted>, meta: { className: 'hidden md:table-cell' } },
        { id: 's', header: 'Estado', cell: ({ row }) => <StatusBadge value={row.original.state} /> },
        { id: 'a', header: '', cell: ({ row }) => <Button size="sm" variant="outline" onClick={() => navigate(`/documents/${row.original.id}`)}>Ver</Button> },
    ], [navigate]);

    const exportCsv = async () => {
        setExportError(null);
        try { downloadText(await fetchText(withQuery('api/v1/documents/export', query), 'text/csv'), 'comprobantes.csv', 'text/csv;charset=utf-8'); }
        catch (e) { setExportError(errorMessage(e)); }
    };
    const total = page.data?.total ?? 0;

    return (
        <>
            <PageHeader title="Comprobantes" description={page.data ? `${total} en total` : undefined}
                actions={<Button variant="outline" onClick={exportCsv}><Download />Exportar CSV</Button>} />
            <form className="grid gap-3 md:grid-cols-6" onSubmit={(e) => { e.preventDefault(); setOffset(0); setFilter(draft); }}>
                <div className="md:col-span-2"><Field label="Buscar"><Input value={draft.q} onChange={(e) => setDraft({ ...draft, q: e.target.value })} placeholder="Número, clave, RUC o cliente" /></Field></div>
                <Field label="Estado"><NativeSelect value={draft.state} onChange={(e) => setDraft({ ...draft, state: e.target.value })}><option value="">Todos</option>{Object.entries(STATE_LABELS).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
                <Field label="Tipo"><NativeSelect value={draft.type} onChange={(e) => setDraft({ ...draft, type: e.target.value })}><option value="">Todos</option>{Object.entries(DOCUMENT_TYPES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
                <Field label="Desde"><Input type="date" value={draft.from} onChange={(e) => setDraft({ ...draft, from: e.target.value })} /></Field>
                <Field label="Hasta"><Input type="date" value={draft.to} onChange={(e) => setDraft({ ...draft, to: e.target.value })} /></Field>
                <div className="md:col-span-6 flex gap-2"><Button type="submit">Buscar</Button><Button type="button" variant="ghost" onClick={() => { setDraft(EMPTY); setFilter(EMPTY); setOffset(0); }}>Limpiar</Button></div>
            </form>
            {exportError && <Alert variant="destructive">{exportError}</Alert>}
            <QueryState loading={page.loading} error={page.error} onRetry={page.reload}>
                <DataTable columns={columns} data={page.data?.items ?? []} emptyState="Sin comprobantes" />
            </QueryState>
            <div className="flex justify-end gap-2">
                <Button variant="outline" size="sm" disabled={offset === 0} onClick={() => setOffset(Math.max(0, offset - LIMIT))}>Anterior</Button>
                <Button variant="outline" size="sm" disabled={offset + LIMIT >= total} onClick={() => setOffset(offset + LIMIT)}>Siguiente</Button>
            </div>
        </>
    );
}
