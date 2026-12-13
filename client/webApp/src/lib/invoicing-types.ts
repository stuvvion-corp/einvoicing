/** Contratos de la API de facturación (stuvvion-corp/einvoicing, /api/v1). BigDecimal llega como número o texto. */
export type Amount = number | string;

export interface Issuer { id: string; jurisdiction: string; taxId: string; legalName: string; tradeName?: string | null; environment: number; hasCertificate: boolean }
export interface Establishment { id: string; issuerId: string; code: string; address: string; active: boolean }
export interface EmissionPoint { id: string; establishmentId: string; establishmentCode: string; code: string; active: boolean }
export interface CertificateStatus {
    subject: string; serialHex: string; notBefore: string; notAfter: string; keyAlgorithm: string; fingerprintSha256: string;
    daysToExpiry: number; expiringSoon: boolean;
}

export interface DocumentRow {
    id: string; documentType: string; number: string; accessKey: string; state: string; authorizationNumber?: string | null;
    authorizedAt?: string | null; buyerIdType: string; buyerId: string; buyerName: string; total: Amount; environment: number; createdAt: string;
}
export interface DocumentSearchPage { items: DocumentRow[]; total: number }

export interface FiscalDocument {
    id: string; accessKey: string; documentType: string; environment: number; sequential: number; state: string; taxStatus: string;
    authorizationNumber?: string | null; authorizedAt?: string | null; total: Amount; lastError?: string | null; createdAt: string;
}

export interface InvoiceLine { mainCode: string; description: string; quantity: string; unitPrice: string; discount: string; vat: string }
export interface EmitInvoiceRequest {
    emissionPointId: string; issueDate: string;
    buyer: { idType: string; id: string; name: string; address?: string | null; email?: string | null };
    lines: InvoiceLine[];
    payments: Array<{ method: string; total: string }>;
    tip?: string;
}

export interface Contact {
    id: string; kind: string; idType: string; identification: string; legalName: string; tradeName?: string | null;
    email?: string | null; phone?: string | null; address?: string | null; active: boolean;
}
export interface CatalogItem { id: string; code: string; name: string; kind: string; unitPrice: Amount; vatRate: string; active: boolean }
export interface Page<T> { items: T[]; total: number }

export interface ContingencyStatus {
    mode: 'NORMAL' | 'CONTINGENCY' | string; sriUnavailableSince?: string | null; consecutiveFailures: number; pendingDocuments: number;
    pendingByState: Record<string, number>; oldestPendingAgeSeconds?: number | null; maxHoursToAuthorize: number; note: string;
}
export interface VoidEligibility { eligible: boolean; deadline?: string | null; reason: string; alternative?: string | null }
export interface VoidRequest {
    id: string; documentId: string; status: string; reason: string; deadline: string; requestedAt: string;
    sriReference?: string | null; decidedAt?: string | null; nextStep: string;
}
export interface Totals {
    lineNets: string[]; subtotal: string; discount: string; tip: string; total: string;
    taxes: Array<{ rate: string; label: string; base: string; amount: string }>;
}
