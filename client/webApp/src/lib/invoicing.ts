import { previewInvoiceTotals } from 'sharedLogic';
import { ApiError } from './api';
import type { CertificateStatus, InvoiceLine, Totals } from './invoicing-types';
import { gateway } from './session';

export const DOCUMENT_TYPES: Record<string, string> = {
    '01': 'Factura', '03': 'Liquidación de compra', '04': 'Nota de crédito', '05': 'Nota de débito', '06': 'Guía de remisión', '07': 'Comprobante de retención',
};
export const BUYER_ID_TYPES: Record<string, string> = { '04': 'RUC', '05': 'Cédula', '06': 'Pasaporte', '07': 'Consumidor final', '08': 'Identificación del exterior' };
export const CONSUMER_FINAL = { idType: '07', id: '9999999999999', name: 'CONSUMIDOR FINAL' };
export const VAT_RATES: Record<string, string> = {
    ZERO: '0 %', FIVE: '5 %', TWELVE: '12 %', THIRTEEN: '13 %', FOURTEEN: '14 %', FIFTEEN: '15 %', NOT_SUBJECT: 'No objeto de IVA', EXEMPT: 'Exento de IVA',
};
/** Formas de pago SRI más usadas. El catálogo está "por validar" en el backend: se admite cualquier código de 2 dígitos. */
export const PAYMENT_METHODS: Record<string, string> = {
    '01': 'Sin utilización del sistema financiero', '16': 'Tarjeta de débito', '19': 'Tarjeta de crédito', '20': 'Otros con utilización del sistema financiero',
};
export const STATE_LABELS: Record<string, string> = {
    AUTHORIZED: 'Autorizado', PROCESSING: 'En proceso SRI', SUBMITTED: 'Recibido por el SRI', SUBMISSION_UNCERTAIN: 'Envío incierto',
    RETURNED: 'Devuelto', NOT_AUTHORIZED: 'No autorizado', VALIDATION_FAILED: 'Datos inválidos', FAILED: 'Fallido',
};
export const FINAL_STATES = new Set(['VALIDATION_FAILED', 'AUTHORIZED', 'NOT_AUTHORIZED', 'RETURNED', 'FAILED']);
export const DECIMAL = /^\d+(\.\d+)?$/;

/** Mismo cálculo que el backend (InvoiceCalculator), implementado una sola vez en sharedLogic. null si hay datos inválidos. */
export function previewTotals(lines: InvoiceLine[], tip = '0'): Totals | null {
    const json = previewInvoiceTotals(JSON.stringify(lines), tip);
    return json ? (JSON.parse(json) as Totals) : null;
}

/** Fecha civil de Ecuador continental (AAAA-MM-DD) para la fecha de emisión. */
export function ecuadorToday(): string {
    return new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Guayaquil', year: 'numeric', month: '2-digit', day: '2-digit' }).format(new Date());
}

/** GET de contenido no JSON (RIDE HTML, XML, CSV) con el Bearer de la sesión. */
export async function fetchText(path: string, accept: string): Promise<string> {
    const r = await gateway.requestText(path, accept);
    if (r.status < 200 || r.status >= 300) throw new ApiError(r.status, r.errorMessage ?? `Error HTTP ${r.status}`);
    return r.body;
}

export function downloadText(content: string, filename: string, type: string) {
    const url = URL.createObjectURL(new Blob([content], { type }));
    const a = document.createElement('a');
    a.href = url; a.download = filename; a.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}

/** Carga del certificado .p12 (multipart vía sharedLogic). La contraseña no se guarda en el navegador. */
export async function uploadCertificate(issuerId: string, file: File, password: string): Promise<CertificateStatus> {
    const bytes = new Int8Array(await file.arrayBuffer());
    const r = await gateway.uploadCertificate(issuerId, bytes, password);
    if (r.status < 200 || r.status >= 300) throw new ApiError(r.status, r.errorMessage ?? `Error HTTP ${r.status}`);
    return JSON.parse(r.body) as CertificateStatus;
}
