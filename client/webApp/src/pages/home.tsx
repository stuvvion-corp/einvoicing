import { FilePlus2 } from 'lucide-react';
import { Link, useNavigate } from 'react-router-dom';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { useApi } from '@/hooks/use-api';
import { useSession } from '@/hooks/use-session';
import { dateTime, money } from '@/lib/format';
import type { ContingencyStatus, DocumentSearchPage } from '@/lib/invoicing-types';

/** Inicio: estado del SRI (contingencia) y últimos comprobantes. */
export default function Home() {
    const snap = useSession();
    const navigate = useNavigate();
    const contingency = useApi<ContingencyStatus>('api/v1/contingency/status');
    const recent = useApi<DocumentSearchPage>('api/v1/documents/search', { limit: 8 });
    const c = contingency.data;

    return (
        <>
            <PageHeader title="Inicio" description={snap?.username ?? undefined}
                actions={<Button asChild><Link to="/invoices/new"><FilePlus2 />Nueva factura</Link></Button>} />
            <div className="grid gap-4 md:grid-cols-3">
                <Card>
                    <CardHeader><CardTitle className="text-sm">Servicio del SRI</CardTitle></CardHeader>
                    <CardContent className="grid gap-2 text-sm">
                        {c ? <StatusBadge value={c.mode} /> : <span className="text-muted-foreground">{contingency.error ?? '…'}</span>}
                        {c?.sriUnavailableSince && <span className="text-muted-foreground">Sin respuesta desde {dateTime(c.sriUnavailableSince)}</span>}
                    </CardContent>
                </Card>
                <Card>
                    <CardHeader><CardTitle className="text-sm">Pendientes de autorización</CardTitle></CardHeader>
                    <CardContent className="grid gap-1 text-sm">
                        <span className="text-2xl font-semibold">{c?.pendingDocuments ?? '—'}</span>
                        {c && Object.entries(c.pendingByState).map(([s, n]) => <span key={s} className="flex items-center justify-between"><StatusBadge value={s} />{n}</span>)}
                    </CardContent>
                </Card>
                <Card>
                    <CardHeader><CardTitle className="text-sm">Plazo de autorización</CardTitle></CardHeader>
                    <CardContent className="text-sm text-muted-foreground">{c ? `Hasta ${c.maxHoursToAuthorize} h` : '—'}</CardContent>
                </Card>
            </div>
            {c?.mode === 'CONTINGENCY' && <Alert>{c.note}</Alert>}
            <h2 className="text-base font-semibold">Últimos comprobantes</h2>
            <QueryState loading={recent.loading} error={recent.error} onRetry={recent.reload}>
                <div className="divide-y rounded-lg border">
                    {(recent.data?.items ?? []).length === 0 && <p className="p-4 text-sm text-muted-foreground">Aún no hay comprobantes</p>}
                    {(recent.data?.items ?? []).map((d) => (
                        <button key={d.id} type="button" onClick={() => navigate(`/documents/${d.id}`)}
                            className="flex w-full items-center justify-between gap-3 p-3 text-left text-sm hover:bg-muted/50">
                            <span className="grid"><span className="font-medium">{d.number} · {d.buyerName}</span><span className="text-muted-foreground">{dateTime(d.createdAt)}</span></span>
                            <span className="flex items-center gap-3">{money(d.total)}<StatusBadge value={d.state} /></span>
                        </button>
                    ))}
                </div>
            </QueryState>
        </>
    );
}
