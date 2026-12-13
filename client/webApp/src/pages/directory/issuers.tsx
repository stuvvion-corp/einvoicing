import { KeyRound, Plus } from 'lucide-react';
import { useState } from 'react';
import { Field, FormDialog } from '@/components/shared/form-dialog';
import { NativeSelect } from '@/components/shared/native-select';
import { PageHeader } from '@/components/shared/page-header';
import { QueryState } from '@/components/shared/query-state';
import { StatusBadge } from '@/components/shared/status-badge';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Card, CardContent, CardHeader, CardTitle } from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { useApi } from '@/hooks/use-api';
import { usePermissions } from '@/hooks/use-permissions';
import { api } from '@/lib/api';
import { date } from '@/lib/format';
import { uploadCertificate } from '@/lib/invoicing';
import type { CertificateStatus, EmissionPoint, Establishment, Issuer } from '@/lib/invoicing-types';

const CODE3 = /^\d{3}$/;

/** Emisores, establecimientos, puntos de emisión y certificado de firma. Las altas y la carga del .p12 requieren OWNER. */
export default function Issuers() {
    const { owner } = usePermissions();
    const issuers = useApi<Issuer[]>('api/v1/issuers');
    const [open, setOpen] = useState(false);
    const [f, setF] = useState({ taxId: '', legalName: '', tradeName: '', matrixAddress: '', accountingRequired: 'false', rimpeLegend: '' });

    return (
        <>
            <PageHeader title="Emisores" description="Datos tributarios y firma electrónica"
                actions={owner && <Button onClick={() => { setF({ taxId: '', legalName: '', tradeName: '', matrixAddress: '', accountingRequired: 'false', rimpeLegend: '' }); setOpen(true); }}><Plus />Nuevo emisor</Button>} />
            <QueryState loading={issuers.loading} error={issuers.error} onRetry={issuers.reload}>
                {issuers.data?.length === 0 && <Alert>Sin emisores registrados.</Alert>}
                <div className="grid gap-4">{(issuers.data ?? []).map((i) => <IssuerCard key={i.id} issuer={i} owner={owner} onChanged={issuers.reload} />)}</div>
            </QueryState>
            <FormDialog open={open} onOpenChange={setOpen} title="Nuevo emisor" description="Se crea en ambiente de pruebas." submitLabel="Crear"
                canSubmit={/^\d{13}$/.test(f.taxId) && !!f.legalName.trim() && !!f.matrixAddress.trim()}
                onSubmit={async () => {
                    await api.post('api/v1/issuers', {
                        jurisdiction: 'EC', taxId: f.taxId, legalName: f.legalName.trim(), tradeName: f.tradeName.trim() || null, matrixAddress: f.matrixAddress.trim(),
                        accountingRequired: f.accountingRequired === 'true', rimpeLegend: f.rimpeLegend.trim() || null, environment: 1,
                    });
                    await issuers.reload();
                }}>
                <div className="grid grid-cols-2 gap-3">
                    <Field label="RUC"><Input value={f.taxId} inputMode="numeric" maxLength={13} onChange={(e) => setF({ ...f, taxId: e.target.value.replace(/\D/g, '') })} /></Field>
                    <Field label="Obligado a contabilidad"><NativeSelect value={f.accountingRequired} onChange={(e) => setF({ ...f, accountingRequired: e.target.value })}><option value="false">No</option><option value="true">Sí</option></NativeSelect></Field>
                    <div className="col-span-2"><Field label="Razón social"><Input value={f.legalName} onChange={(e) => setF({ ...f, legalName: e.target.value })} /></Field></div>
                    <Field label="Nombre comercial"><Input value={f.tradeName} onChange={(e) => setF({ ...f, tradeName: e.target.value })} /></Field>
                    <Field label="Leyenda RIMPE (si aplica)"><Input value={f.rimpeLegend} onChange={(e) => setF({ ...f, rimpeLegend: e.target.value })} /></Field>
                    <div className="col-span-2"><Field label="Dirección matriz"><Input value={f.matrixAddress} onChange={(e) => setF({ ...f, matrixAddress: e.target.value })} /></Field></div>
                </div>
            </FormDialog>
        </>
    );
}

function IssuerCard({ issuer, owner, onChanged }: { issuer: Issuer; owner: boolean; onChanged: () => Promise<void> }) {
    const base = `api/v1/issuers/${encodeURIComponent(issuer.id)}`;
    const establishments = useApi<Establishment[]>(`${base}/establishments`);
    const points = useApi<EmissionPoint[]>(`${base}/emission-points`);
    const cert = useApi<CertificateStatus>(issuer.hasCertificate ? `${base}/certificate` : null);
    const [dialog, setDialog] = useState<'cert' | 'est' | Establishment | null>(null);
    const [file, setFile] = useState<File | null>(null);
    const [password, setPassword] = useState('');
    const [code, setCode] = useState('');
    const [address, setAddress] = useState('');
    const c = cert.data;

    return (
        <Card>
            <CardHeader className="flex flex-row items-start justify-between gap-2">
                <div><CardTitle>{issuer.legalName}</CardTitle><p className="text-sm text-muted-foreground">{issuer.taxId} · {issuer.environment === 2 ? 'Producción' : 'Pruebas'}</p></div>
                {owner && <div className="flex flex-wrap gap-2">
                    <Button size="sm" variant="outline" onClick={() => { setFile(null); setPassword(''); setDialog('cert'); }}><KeyRound />{issuer.hasCertificate ? 'Reemplazar firma' : 'Cargar firma'}</Button>
                    <Button size="sm" variant="outline" onClick={() => { setCode(''); setAddress(''); setDialog('est'); }}><Plus />Establecimiento</Button>
                </div>}
            </CardHeader>
            <CardContent className="grid gap-3 text-sm">
                {!issuer.hasCertificate && <Alert variant="destructive">Sin certificado de firma: no se pueden firmar comprobantes.</Alert>}
                {cert.error && <Alert variant="destructive">{cert.error}</Alert>}
                {c && <div className="grid gap-1">
                    <span>Titular: {c.subject}</span>
                    <span className="text-muted-foreground">Vigencia {date(c.notBefore.slice(0, 10))} → {date(c.notAfter.slice(0, 10))} · {c.daysToExpiry} días</span>
                    {c.expiringSoon && <Alert variant="destructive">El certificado vence pronto.</Alert>}
                </div>}
                <QueryState loading={establishments.loading} error={establishments.error} onRetry={establishments.reload}>
                    <div className="divide-y rounded border">
                        {(establishments.data ?? []).length === 0 && <p className="p-2 text-muted-foreground">Sin establecimientos</p>}
                        {(establishments.data ?? []).map((e) => {
                            const ps = (points.data ?? []).filter((p) => p.establishmentId === e.id);
                            return (
                                <div key={e.id} className="flex items-center justify-between gap-2 p-2">
                                    <span className="grid"><span className="font-medium">{e.code} · {e.address}</span><span className="text-muted-foreground">{ps.map((p) => `${p.establishmentCode}-${p.code}`).join(', ') || 'Sin puntos de emisión'}</span></span>
                                    <span className="flex items-center gap-2">{!e.active && <StatusBadge value="DISABLED" />}{owner && <Button size="sm" variant="ghost" onClick={() => { setCode(''); setDialog(e); }}>+ Punto</Button>}</span>
                                </div>
                            );
                        })}
                    </div>
                </QueryState>
            </CardContent>
            <FormDialog open={dialog === 'cert'} onOpenChange={(o) => { if (!o) { setDialog(null); setPassword(''); } }} title="Certificado de firma (.p12)"
                description="La contraseña se valida en el servidor y no se guarda en este navegador." submitLabel="Cargar" canSubmit={!!file && !!password}
                onSubmit={async () => { if (file) { await uploadCertificate(issuer.id, file, password); setPassword(''); await onChanged(); await cert.reload(); } }}>
                <Field label="Archivo"><Input type="file" accept=".p12,.pfx,application/x-pkcs12" onChange={(e) => setFile(e.target.files?.[0] ?? null)} /></Field>
                <Field label="Contraseña"><Input type="password" autoComplete="off" value={password} onChange={(e) => setPassword(e.target.value)} /></Field>
            </FormDialog>
            <FormDialog open={dialog === 'est'} onOpenChange={(o) => { if (!o) setDialog(null); }} title="Nuevo establecimiento" submitLabel="Crear" canSubmit={CODE3.test(code) && !!address.trim()}
                onSubmit={async () => { await api.post(`${base}/establishments`, { code, address: address.trim() }); await establishments.reload(); }}>
                <Field label="Código (001)"><Input value={code} inputMode="numeric" maxLength={3} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} /></Field>
                <Field label="Dirección"><Input value={address} onChange={(e) => setAddress(e.target.value)} /></Field>
            </FormDialog>
            <FormDialog open={typeof dialog === 'object' && dialog !== null} onOpenChange={(o) => { if (!o) setDialog(null); }}
                title={`Nuevo punto de emisión${typeof dialog === 'object' && dialog ? ` en ${dialog.code}` : ''}`} submitLabel="Crear" canSubmit={CODE3.test(code)}
                onSubmit={async () => { if (typeof dialog === 'object' && dialog) { await api.post(`${base}/establishments/${encodeURIComponent(dialog.id)}/emission-points`, { code }); await points.reload(); } }}>
                <Field label="Código (001)"><Input value={code} inputMode="numeric" maxLength={3} onChange={(e) => setCode(e.target.value.replace(/\D/g, ''))} /></Field>
            </FormDialog>
        </Card>
    );
}
