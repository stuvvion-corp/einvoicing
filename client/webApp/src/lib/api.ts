import { gateway } from './session';

export class ApiError extends Error {
  constructor(public status: number, message: string) {
    super(message);
  }
}

type Query = Record<string, string | number | boolean | undefined | null>;

export function withQuery(path: string, query?: Query): string {
  if (!query) return path;
  const qs = new URLSearchParams();
  Object.entries(query).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') qs.set(k, String(v));
  });
  const s = qs.toString();
  return s ? `${path}?${s}` : path;
}

async function parse<T>(res: { status: number; body: string; errorMessage?: string | null }): Promise<T> {
  if (res.status < 200 || res.status >= 300) {
    throw new ApiError(res.status, res.errorMessage ?? (res.status === 0 ? 'Sin conexión con el servidor' : `Error HTTP ${res.status}`));
  }
  return (res.body ? JSON.parse(res.body) : undefined) as T;
}

async function request<T>(method: string, path: string, body?: unknown): Promise<T> {
  return parse<T>(await gateway.request(method, path, body === undefined ? null : JSON.stringify(body)));
}

/** Rutas relativas a la base URL del backend de este producto. */
export const api = {
  get: <T,>(path: string, query?: Query) => request<T>('GET', withQuery(path, query)),
  post: <T,>(path: string, body?: unknown, query?: Query) => request<T>('POST', withQuery(path, query), body ?? {}),
  /** POST sin cuerpo (endpoints que no aceptan JSON). */
  postEmpty: <T,>(path: string) => request<T>('POST', path),
  /** POST con `Idempotency-Key`: reintentar con la misma clave no duplica la operación. */
  postIdempotent: async <T,>(path: string, body: unknown, idempotencyKey: string) =>
    parse<T>(await gateway.requestIdempotent('POST', path, JSON.stringify(body), idempotencyKey)),
  /** Igual que postIdempotent con el JSON ya serializado (montos como números exactos). */
  postIdempotentRaw: async <T,>(path: string, json: string, idempotencyKey: string) =>
    parse<T>(await gateway.requestIdempotent('POST', path, json, idempotencyKey)),
  patch: <T,>(path: string, body: unknown) => request<T>('PATCH', path, body),
  put: <T,>(path: string, body: unknown) => request<T>('PUT', path, body),
  del: <T,>(path: string) => request<T>('DELETE', path),
};

export const errorMessage = (e: unknown) => (e instanceof Error ? e.message : 'Error inesperado');
