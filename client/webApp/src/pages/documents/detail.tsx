import { FileCode2, Printer, RotateCw } from 'lucide-react';
import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { ConfirmDialog } from '@/components/shared/confirm-dialog';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { useApi } from '@/hooks/use-api';
import { usePermissions } from '@/hooks/use-permissions';
import { api, errorMessage } from '@/lib/api';
import { dateTime, money } from '@/lib/format';
import { DOCUMENT_TYPES, FINAL_STATES, downloadText, fetchText } from '@/lib/invoicing';
import type { FiscalDocument, VoidEligibility, VoidRequest } from '@/lib/invoicing-types';

const Row = ({ label, children }: { label: string; children: React.ReactNode }) => (
    <div className="flex justify-between gap-4 py-1 text-sm"><span className="text-muted-foreground">{label}</span><span className="text-right font-medium break-all">{children}</span></div>
);

/** Detalle: estados técnico/SRI con sondeo mientras no es final, reintento, RIDE, XML y anulación. */
export default function DocumentDetail() {
    const { id = '' } = useParams();
    const base = `api/v1/invoices/${encodeURIComponent(id)}`;
    const doc = useApi<FiscalDocument>(base);
    const [message, setMessage] = useState<string | null>(null);
    const [ride, setRide] = useState<string | null>(null);
    const d = doc.data;

    useEffect(() => {
        if (!d || FINAL_STATES.has(d.state)) return;
        const t = setTimeout(() => { void doc.reload(); }, 5000);
        return () => clearTimeout(t);
    }, [d, doc]);

    const run = async (fn: () => Promise<void>) => { setMessage(null); try { await fn(); } catch (e) { setMessage(errorMessage(e)); } };

    return (
        <>
            <PageHeader title={d ? `${DOCUMENT_TYPES[d.documentType] ?? d.documentType} ${String(d.sequential).padStart(9, '0')}` : 'Comprobante'} description={d?.accessKey}
                actions={d && <div className="flex flex-wrap gap-2">
                    {!FINAL_STATES.has(d.state) && <Button variant="outline" onClick={() => run(async () => { await api.postEmpty(`${base}/retry`); setMessage('Reintento encolado'); await doc.reload(); })}><RotateCw />Reintentar envío</Button>}
                    {d.state === 'AUTHORIZED' && <>
                        <Button variant="outline" onClick={() => run(async () => setRide(await fetchText(`${base}/ride`, 'text/html')))}><Printer />RIDE</Button>
                        <Button variant="outline" onClick={() => run(async () => downloadText(await fetchText(`${base}/xml?kind=XML_AUTHORIZED`, 'application/xml'), `${d.accessKey}.xml`, 'application/xml'))}><FileCode2 />XML</Button>
                    </>}
                </div>} />
            {message && <Alert>{message}</Alert>}
            <QueryState loading={doc.loading && !d} error={doc.error} onRetry={doc.reload}>
                {d && <div className="grid gap-4 md:grid-cols-2">
                    <Card>
                        <CardHeader><CardTitle className="flex gap-2 text-sm"><StatusBadge value={d.state} /><StatusBadge value={d.taxStatus} /></CardTitle></CardHeader>
                        <CardContent>
                            <Row label="Ambiente">{d.environment === 2 ? 'Producción' : 'Pruebas'}</Row>
                            <Row label="Total">{money(d.total)}</Row>
                            <Row label="Creado">{dateTime(d.createdAt)}</Row>
                            <Row label="Autorización">{d.authorizationNumber ?? '—'}</Row>
                            <Row label="Autorizado">{dateTime(d.authorizedAt)}</Row>
                            {d.lastError && <Alert variant="destructive" className="mt-2">{d.lastError}</Alert>}
                        </CardContent>
                    </Card>
                    {d.state === 'AUTHORIZED' && <VoidCard base={base} />}
                </div>}
            </QueryState>
            <Dialog open={ride !== null} onOpenChange={(o) => { if (!o) setRide(null); }}>
                <DialogContent className="max-w-4xl">
                    <DialogHeader><DialogTitle>RIDE</DialogTitle></DialogHeader>
                    {/* sandbox sin scripts: el HTML del backend se muestra aislado del origen de la app */}
                    <iframe title="RIDE" sandbox="allow-modals" srcDoc={ride ?? ''} className="h-[70vh] w-full rounded border bg-white" />
                </DialogContent>
            </Dialog>
        </>
    );
}

function VoidCard({ base }: { base: string }) {
    const { owner } = usePermissions();
    const eligibility = useApi<VoidEligibility>(`${base}/void-eligibility`);
    const requests = useApi<VoidRequest[]>(`${base}/void-requests`);
    const [requesting, setRequesting] = useState(false);
    const [reason, setReason] = useState('');
    const [filing, setFiling] = useState<VoidRequest | null>(null);
    const [sriRef, setSriRef] = useState('');
    const [decision, setDecision] = useState<{ r: VoidRequest; confirmed: boolean } | null>(null);
    const [cancelling, setCancelling] = useState<VoidRequest | null>(null);
    const reload = async () => { await Promise.all([eligibility.reload(), requests.reload()]); };
    const e = eligibility.data;
    const vr = (r: VoidRequest) => `api/v1/void-requests/${encodeURIComponent(r.id)}`;

    return (
        <Card>
            <CardHeader><CardTitle className="text-sm">Anulación</CardTitle></CardHeader>
            <CardContent className="grid gap-3 text-sm">
                {eligibility.error && <Alert variant="destructive">{eligibility.error}</Alert>}
                {e && <>
                    <p>{e.reason}</p>
                    {e.deadline && <p className="text-muted-foreground">Plazo: {dateTime(e.deadline)}</p>}
                    {e.alternative && <p className="text-muted-foreground">{e.alternative}</p>}
                    {e.eligible && owner && <Button className="w-fit" variant="outline" onClick={() => { setReason(''); setRequesting(true); }}>Solicitar anulación</Button>}
                </>}
                {(requests.data ?? []).map((r) => (
                    <div key={r.id} className="grid gap-1 rounded border p-2">
                        <div className="flex items-center justify-between"><span className="font-medium">{r.reason}</span><StatusBadge value={r.status} /></div>
                        <span className="text-muted-foreground">{r.nextStep} · plazo {dateTime(r.deadline)}</span>
                        {owner && r.status === 'REQUESTED' && <div className="flex gap-2">
                            <Button size="sm" variant="outline" onClick={() => { setSriRef(''); setFiling(r); }}>Presentada en SRI</Button>
                            <Button size="sm" variant="ghost" onClick={() => setCancelling(r)}>Cancelar</Button>
                        </div>}
                        {owner && r.status === 'FILED_IN_SRI' && <div className="flex gap-2">
                            <Button size="sm" variant="outline" onClick={() => setDecision({ r, confirmed: true })}>Receptor aceptó</Button>
                            <Button size="sm" variant="ghost" onClick={() => setDecision({ r, confirmed: false })}>Receptor rechazó</Button>
                        </div>}
                    </div>
                ))}
            </CardContent>
            <FormDialog open={requesting} onOpenChange={setRequesting} title="Solicitar anulación" submitLabel="Solicitar" canSubmit={reason.trim().length >= 5}
                onSubmit={async () => { await api.post(`${base}/void-requests`, { reason: reason.trim() }); await reload(); }}>
                <Field label="Motivo"><Input value={reason} onChange={(ev) => setReason(ev.target.value)} /></Field>
            </FormDialog>
            <FormDialog open={!!filing} onOpenChange={(o) => { if (!o) setFiling(null); }} title="Registrar presentación en el SRI" submitLabel="Guardar"
                onSubmit={async () => { if (filing) { await api.post(`${vr(filing)}/filed`, { sriReference: sriRef.trim() || null }); await reload(); } }}>
                <Field label="Referencia del SRI (opcional)"><Input value={sriRef} onChange={(ev) => setSriRef(ev.target.value)} /></Field>
            </FormDialog>
            <ConfirmDialog open={!!decision} onOpenChange={(o) => { if (!o) setDecision(null); }} title={decision?.confirmed ? 'Confirmar anulación' : 'Registrar rechazo'}
                description={decision?.confirmed ? 'El receptor aceptó la anulación en el portal del SRI.' : 'El receptor rechazó la anulación en el portal del SRI.'}
                confirmLabel="Registrar" onConfirm={async () => { if (decision) { await api.post(`${vr(decision.r)}/receiver-decision`, { confirmed: decision.confirmed }); await reload(); } }} />
            <ConfirmDialog open={!!cancelling} onOpenChange={(o) => { if (!o) setCancelling(null); }} title="Cancelar solicitud" description="La solicitud de anulación quedará cancelada."
                confirmLabel="Cancelar solicitud" destructive onConfirm={async () => { if (cancelling) { await api.postEmpty(`${vr(cancelling)}/cancel`); await reload(); } }} />
        </Card>
    );
}
