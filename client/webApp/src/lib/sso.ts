import { session, startSession } from '@/lib/session';

/**
 * Shared sign-in with the other STUVVION apps (customers). Management keeps one HttpOnly cookie for the browser;
 * each app trades it for a session of its own, so no app shares a refresh token with another.
 *  - restoreSharedSession(): no session in this tab → ask Management for one using the cookie (signed in elsewhere).
 *  - shareSession(): signed in here → make sure the cookie exists so the other apps open without asking again.
 *  - signOutEverywhere(): end the shared session too, then sign out here.
 * Requires this origin in Management's CORS_ALLOWED_ORIGINS (credentials: include).
 */
const BASE = (import.meta.env.VITE_STUVVION_AUTH_BASE_URL as string) ?? '';
const AUTH = `${BASE}/api/v1/tenant/auth`;
// WebSessionStorage.PREFIX + TokenStore key: where sharedLogic keeps this tab's tokens.
const TOKENS_KEY = 'stuvvion.session.auth.tokens';
const SHARED_KEY = 'stuvvion.session.shared';

type Issued = { accessToken: string; refreshToken: string; expiresInSeconds: number };

async function call(path: string, init: RequestInit = {}): Promise<Response | null> {
  const ctl = new AbortController();
  const timer = window.setTimeout(() => ctl.abort(), 5000);
  try { return await fetch(`${AUTH}${path}`, { method: 'POST', credentials: 'include', signal: ctl.signal, ...init }); }
  catch { return null; } // network down or origin not allowed: behave as "no shared session"
  finally { window.clearTimeout(timer); }
}

async function restoreSharedSession(): Promise<void> {
  if (!BASE || sessionStorage.getItem(TOKENS_KEY)) return;
  const res = await call('/session');
  if (!res || !res.ok) return;
  const t = (await res.json()) as Issued;
  sessionStorage.setItem(SHARED_KEY, '1'); // the cookie already exists: nothing to create
  session.adoptTokens(t.accessToken, t.refreshToken, t.expiresInSeconds);
}

async function shareSession(): Promise<void> {
  if (!BASE || sessionStorage.getItem(SHARED_KEY)) return;
  let access: string | undefined;
  try { access = JSON.parse(sessionStorage.getItem(TOKENS_KEY) ?? 'null')?.accessToken; } catch { /* unreadable: skip */ }
  if (!access) return;
  const res = await call('/sso-cookie', { headers: { Authorization: `Bearer ${access}` } });
  if (res?.ok) sessionStorage.setItem(SHARED_KEY, '1');
}

/** Boot: restore from the cookie if this tab has nothing, then start the session. Returns the cleanup. */
export function startWithSharedSession(): () => void {
  void restoreSharedSession().finally(startSession);
  return session.observe((s: { status: string }) => {
    if (s.status === 'SIGNED_IN') void shareSession();
  });
}

export async function signOutEverywhere(): Promise<void> {
  const shared = !!sessionStorage.getItem(SHARED_KEY);
  sessionStorage.removeItem(SHARED_KEY);
  if (shared) await call('/sso-logout');
  session.signOut();
}
