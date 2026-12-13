import { signOutEverywhere } from '@/lib/sso';

/** Must match WebSessionStorage (sharedLogic/src/jsMain): same key and limit. */
const ACTIVITY_KEY = 'stuvvion.session.lastActivity';
export const IDLE_LIMIT_MS = 30 * 60 * 1000;
const EVENTS = ['pointerdown', 'keydown', 'wheel', 'touchstart'] as const;

/**
 * Records user activity (at most every 15 s) and signs the tab out after IDLE_LIMIT_MS without any. A reload keeps the
 * session because the stored tokens are only discarded once that limit has passed.
 */
export function startIdleWatch(): () => void {
  let lastWrite = 0;
  const touch = () => {
    const now = Date.now();
    if (now - lastWrite < 15_000) return;
    lastWrite = now;
    sessionStorage.setItem(ACTIVITY_KEY, String(now));
  };
  const check = () => {
    const last = Number(sessionStorage.getItem(ACTIVITY_KEY) ?? 0); // removed on sign-out, so this fires once
    if (last > 0 && Date.now() - last > IDLE_LIMIT_MS) void signOutEverywhere();
  };
  EVENTS.forEach((e) => window.addEventListener(e, touch, { passive: true }));
  document.addEventListener('visibilitychange', check);
  const timer = window.setInterval(check, 60_000);
  return () => {
    EVENTS.forEach((e) => window.removeEventListener(e, touch));
    document.removeEventListener('visibilitychange', check);
    window.clearInterval(timer);
  };
}
