import { Plus, Trash2 } from 'lucide-react';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useNavigate } from 'react-router-dom';
import { Field } from '@/components/shared/form-dialog';
import { NativeSelect } from '@/components/shared/native-select';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Dialog, DialogContent, DialogHeader, DialogTitle } from '@/components/ui/dialog';
import { Input } from '@/components/ui/input';
import { useApi } from '@/hooks/use-api';
import { api, errorMessage } from '@/lib/api';
import { money, newIdempotencyKey } from '@/lib/format';
import { BUYER_ID_TYPES, CONSUMER_FINAL, DECIMAL, PAYMENT_METHODS, VAT_RATES, ecuadorToday, previewTotals } from '@/lib/invoicing';
import type { CatalogItem, Contact, EmissionPoint, EmitInvoiceRequest, FiscalDocument, InvoiceLine, Issuer, Page } from '@/lib/invoicing-types';

const blankLine = (): InvoiceLine => ({ mainCode: '', description: '', quantity: '1', unitPrice: '', discount: '0', vat: 'FIFTEEN' });

/**
 * Emisión de factura (`POST /invoices`, 202). La clave de idempotencia se conserva mientras el contenido no cambie: un
 * reintento tras un fallo de red no duplica el comprobante. Un pago por el total calculado (el backend exige que cuadren).
 */
export default function NewInvoice() {
    const navigate = useNavigate();
    const issuers = useApi<Issuer[]>('api/v1/issuers');
    const [issuerId, setIssuerId] = useState('');
    const points = useApi<EmissionPoint[]>(issuerId ? `api/v1/issuers/${encodeURIComponent(issuerId)}/emission-points` : null);
    const [pointId, setPointId] = useState('');
    const [buyer, setBuyer] = useState({ idType: '05', id: '', name: '', email: '', address: '' });
    const [lines, setLines] = useState<InvoiceLine[]>([blankLine()]);
    const [method, setMethod] = useState('01');
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [picker, setPicker] = useState<'contacts' | 'catalog' | null>(null);
    const attempt = useRef<{ body: string; key: string } | null>(null);

    const issuer = issuers.data?.find((i) => i.id === issuerId);
    const activePoints = (points.data ?? []).filter((p) => p.active);
    useEffect(() => { if (!issuerId && issuers.data?.length === 1) setIssuerId(issuers.data[0].id); }, [issuers.data, issuerId]);
    useEffect(() => { if (!pointId && activePoints.length === 1) setPointId(activePoints[0].id); // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [points.data, pointId]);

    const totals = useMemo(() => previewTotals(lines), [lines]);
    const consumerFinal = buyer.idType === CONSUMER_FINAL.idType;
    const linesValid = lines.every((l) => l.mainCode.trim() && l.description.trim() && DECIMAL.test(l.quantity) && Number(l.quantity) > 0
        && DECIMAL.test(l.unitPrice) && DECIMAL.test(l.discount || '0'));
    const canEmit = !busy && !!pointId && !!totals && linesValid && !!buyer.id.trim() && !!buyer.name.trim()
        && /^\d{2}$/.test(method) && (!buyer.email || buyer.email.includes('@'));

    const setLine = (i: number, patch: Partial<InvoiceLine>) => setLines(lines.map((l, j) => (j === i ? { ...l, ...patch } : l)));
    const setIdType = (idType: string) => setBuyer(idType === CONSUMER_FINAL.idType
        ? { ...buyer, idType, id: CONSUMER_FINAL.id, name: CONSUMER_FINAL.name }
        : { ...buyer, idType, ...(buyer.id === CONSUMER_FINAL.id ? { id: '', name: '' } : {}) });

    const emit = async () => {
        if (!totals || !canEmit) return;
        const request: EmitInvoiceRequest = {
            emissionPointId: pointId,
            issueDate: ecuadorToday(),
            buyer: { idType: buyer.idType, id: buyer.id.trim(), name: buyer.name.trim(), address: buyer.address.trim() || null, email: buyer.email.trim() || null },
            lines: lines.map((l) => ({ ...l, mainCode: l.mainCode.trim(), description: l.description.trim(), discount: l.discount || '0' })),
            payments: [{ method, total: totals.total }],
        };
        // El backend recibe números (BigDecimal): se envían como literales JSON sin pasar por float.
        const body = JSON.stringify(request).replace(/"(quantity|unitPrice|discount|total)":"(-?\d+(?:\.\d+)?)"/g, '"$1":$2');
        const key = attempt.current?.body === body ? attempt.current.key : newIdempotencyKey();
        attempt.current = { body, key };
        setBusy(true); setError(null);
        try {
            const doc = await api.postIdempotentRaw<FiscalDocument>('api/v1/invoices', body, key);
            attempt.current = null;
            navigate(`/documents/${doc.id}`);
        } catch (e) {
            setError(errorMessage(e));
        } finally {
            setBusy(false);
        }
    };

    return (
        <>
            <PageHeader title="Nueva factura" description={issuer ? `${issuer.legalName} · ${issuer.environment === 2 ? 'Producción' : 'Pruebas'}` : undefined} />
            <QueryState loading={issuers.loading} error={issuers.error} onRetry={issuers.reload}>
                {issuers.data?.length === 0 ? <Alert>Registre un emisor en Emisores antes de facturar.</Alert> : <div className="grid gap-4">
                    <Card>
                        <CardHeader><CardTitle className="text-sm">Emisor</CardTitle></CardHeader>
                        <CardContent className="grid gap-3 md:grid-cols-2">
                            <Field label="Emisor"><NativeSelect value={issuerId} onChange={(e) => { setIssuerId(e.target.value); setPointId(''); }}><option value="">Selecciona…</option>{(issuers.data ?? []).map((i) => <option key={i.id} value={i.id}>{i.taxId} · {i.legalName}</option>)}</NativeSelect></Field>
                            <Field label="Punto de emisión"><NativeSelect value={pointId} onChange={(e) => setPointId(e.target.value)}><option value="">Selecciona…</option>{activePoints.map((p) => <option key={p.id} value={p.id}>{p.establishmentCode}-{p.code}</option>)}</NativeSelect></Field>
                            {issuer && !issuer.hasCertificate && <Alert variant="destructive" className="md:col-span-2">El emisor no tiene certificado de firma cargado.</Alert>}
                        </CardContent>
                    </Card>
                    <Card>
                        <CardHeader className="flex flex-row items-center justify-between"><CardTitle className="text-sm">Cliente</CardTitle><Button size="sm" variant="outline" onClick={() => setPicker('contacts')}>Desde contactos</Button></CardHeader>
                        <CardContent className="grid gap-3 md:grid-cols-2">
                            <Field label="Tipo de identificación"><NativeSelect value={buyer.idType} onChange={(e) => setIdType(e.target.value)}>{Object.entries(BUYER_ID_TYPES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
                            <Field label="Identificación"><Input value={buyer.id} readOnly={consumerFinal} maxLength={20} onChange={(e) => setBuyer({ ...buyer, id: e.target.value.trim() })} /></Field>
                            <Field label="Razón social / nombres"><Input value={buyer.name} maxLength={300} onChange={(e) => setBuyer({ ...buyer, name: e.target.value })} /></Field>
                            <Field label="Correo (opcional)"><Input type="email" value={buyer.email} maxLength={300} onChange={(e) => setBuyer({ ...buyer, email: e.target.value.trim() })} /></Field>
                            <div className="md:col-span-2"><Field label="Dirección (opcional)"><Input value={buyer.address} maxLength={300} onChange={(e) => setBuyer({ ...buyer, address: e.target.value })} /></Field></div>
                        </CardContent>
                    </Card>
                    <Card>
                        <CardHeader className="flex flex-row items-center justify-between"><CardTitle className="text-sm">Detalle</CardTitle>
                            <div className="flex gap-2"><Button size="sm" variant="outline" onClick={() => setPicker('catalog')}>Desde catálogo</Button><Button size="sm" variant="outline" onClick={() => setLines([...lines, blankLine()])}><Plus />Línea</Button></div>
                        </CardHeader>
                        <CardContent className="grid gap-3">
                            {lines.map((l, i) => (
                                <div key={i} className="grid gap-2 rounded border p-3 md:grid-cols-12">
                                    <div className="md:col-span-2"><Field label="Código"><Input value={l.mainCode} maxLength={25} onChange={(e) => setLine(i, { mainCode: e.target.value })} /></Field></div>
                                    <div className="md:col-span-4"><Field label="Descripción"><Input value={l.description} maxLength={300} onChange={(e) => setLine(i, { description: e.target.value })} /></Field></div>
                                    <div className="md:col-span-1"><Field label="Cant."><Input inputMode="decimal" value={l.quantity} onChange={(e) => setLine(i, { quantity: e.target.value.trim() })} /></Field></div>
                                    <div className="md:col-span-2"><Field label="Precio"><Input inputMode="decimal" value={l.unitPrice} onChange={(e) => setLine(i, { unitPrice: e.target.value.trim() })} /></Field></div>
                                    <div className="md:col-span-1"><Field label="Desc."><Input inputMode="decimal" value={l.discount} onChange={(e) => setLine(i, { discount: e.target.value.trim() })} /></Field></div>
                                    <div className="md:col-span-2 flex items-end gap-1">
                                        <Field label="IVA"><NativeSelect value={l.vat} onChange={(e) => setLine(i, { vat: e.target.value })}>{Object.entries(VAT_RATES).map(([k, v]) => <option key={k} value={k}>{v}</option>)}</NativeSelect></Field>
                                        {lines.length > 1 && <Button size="icon" variant="ghost" aria-label="Quitar línea" onClick={() => setLines(lines.filter((_, j) => j !== i))}><Trash2 /></Button>}
                                    </div>
                                    <span className="text-right text-sm text-muted-foreground md:col-span-12">Neto: {money(totals?.lineNets[i])}</span>
                                </div>
                            ))}
                        </CardContent>
                    </Card>
                    <Card>
                        <CardHeader><CardTitle className="text-sm">Totales y pago</CardTitle></CardHeader>
                        <CardContent className="grid gap-2 text-sm">
                            {!totals ? <Alert variant="destructive">Revise cantidades, precios y descuentos.</Alert> : <>
                                <div className="flex justify-between"><span>Subtotal</span><span>{money(totals.subtotal)}</span></div>
                                <div className="flex justify-between"><span>Descuento</span><span>{money(totals.discount)}</span></div>
                                {totals.taxes.map((t) => <div key={t.rate} className="flex justify-between"><span>IVA {t.label} (base {money(t.base)})</span><span>{money(t.amount)}</span></div>)}
                                <div className="flex justify-between text-base font-semibold"><span>Total</span><span>{money(totals.total)}</span></div>
                            </>}
                            <Field label="Forma de pago"><NativeSelect value={method} onChange={(e) => setMethod(e.target.value)}>{Object.entries(PAYMENT_METHODS).map(([k, v]) => <option key={k} value={k}>{k} · {v}</option>)}</NativeSelect></Field>
                            <p className="text-xs text-muted-foreground">Catálogo de formas de pago pendiente de validación con la ficha técnica vigente del SRI.</p>
                        </CardContent>
                    </Card>
                    {error && <Alert variant="destructive">{error}</Alert>}
                    <Button disabled={!canEmit} onClick={emit}>{busy ? 'Emitiendo…' : 'Emitir factura'}</Button>
                </div>}
            </QueryState>
            <ContactPicker open={picker === 'contacts'} onClose={() => setPicker(null)} onPick={(c) => {
                setBuyer({ idType: c.idType, id: c.identification, name: c.legalName, email: c.email ?? '', address: c.address ?? '' }); setPicker(null);
            }} />
            <CatalogPicker open={picker === 'catalog'} onClose={() => setPicker(null)} onPick={(item) => {
                const line: InvoiceLine = { mainCode: item.code, description: item.name, quantity: '1', unitPrice: String(item.unitPrice), discount: '0', vat: item.vatRate };
                const onlyBlank = lines.length === 1 && !lines[0].mainCode && !lines[0].description && !lines[0].unitPrice;
                setLines(onlyBlank ? [line] : [...lines, line]); setPicker(null);
            }} />
        </>
    );
}

function SearchDialog<T>({ open, onClose, title, path, render }: { open: boolean; onClose: () => void; title: string; path: string; render: (items: T[]) => React.ReactNode }) {
    const [q, setQ] = useState('');
    const [query, setQuery] = useState('');
    const page = useApi<Page<T>>(open ? path : null, { q: query, limit: 20 });
    return (
        <Dialog open={open} onOpenChange={(o) => { if (!o) onClose(); }}>
            <DialogContent>
                <DialogHeader><DialogTitle>{title}</DialogTitle></DialogHeader>
                <form className="flex gap-2" onSubmit={(e) => { e.preventDefault(); setQuery(q.trim()); }}><Input value={q} onChange={(e) => setQ(e.target.value)} placeholder="Buscar" /><Button type="submit">Buscar</Button></form>
                <QueryState loading={page.loading} error={page.error} onRetry={page.reload}>
                    <div className="max-h-80 divide-y overflow-y-auto rounded border">{render(page.data?.items ?? [])}</div>
                </QueryState>
            </DialogContent>
        </Dialog>
    );
}

const Item = ({ title, subtitle, onClick }: { title: string; subtitle: string; onClick: () => void }) => (
    <button type="button" onClick={onClick} className="grid w-full p-2 text-left text-sm hover:bg-muted/50"><span className="font-medium">{title}</span><span className="text-muted-foreground">{subtitle}</span></button>
);

function ContactPicker({ open, onClose, onPick }: { open: boolean; onClose: () => void; onPick: (c: Contact) => void }) {
    return <SearchDialog<Contact> open={open} onClose={onClose} title="Contactos" path="api/v1/contacts"
        render={(items) => items.filter((c) => c.active).map((c) => <Item key={c.id} title={c.legalName} subtitle={c.identification} onClick={() => onPick(c)} />)} />;
}

function CatalogPicker({ open, onClose, onPick }: { open: boolean; onClose: () => void; onPick: (i: CatalogItem) => void }) {
    return <SearchDialog<CatalogItem> open={open} onClose={onClose} title="Catálogo" path="api/v1/catalog"
        render={(items) => items.filter((i) => i.active).map((i) => <Item key={i.id} title={i.name} subtitle={`${i.code} · ${money(i.unitPrice)} · IVA ${VAT_RATES[i.vatRate] ?? i.vatRate}`} onClick={() => onPick(i)} />)} />;
}
