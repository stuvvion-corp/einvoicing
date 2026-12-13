import { createWebGateway, createWebSession } from 'sharedLogic';

const env = import.meta.env;

// People sign in against Management (customer realm); this app's backend only validates the Management token.
// Tokens live in this tab's sessionStorage (WebSessionStorage): F5 keeps the session; 30 min without activity ends it (lib/idle.ts).
// La API de facturación no admite CORS: por defecto se usa el mismo origen que la web.
export const session = createWebSession(env.VITE_STUVVION_AUTH_BASE_URL, env.VITE_STUVVION_API_BASE_URL || window.location.origin, env.VITE_STUVVION_ENVIRONMENT);
export const gateway = createWebGateway(session);

let started = false; // avoids a double start under React StrictMode
export function startSession() {
  if (started) return;
  started = true;
  session.start();
}

/** Wraps a facade call that reports `null` on success or a user-facing message. Rejects with that message. */
export function publicCall(run: (done: (error: string | null | undefined) => void) => void): Promise<void> {
  return new Promise((resolve, reject) => run((error) => (error ? reject(new Error(error)) : resolve())));
}
