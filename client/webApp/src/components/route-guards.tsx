import type { ReactNode } from 'react';
import { Navigate } from 'react-router-dom';
import { Alert } from '@/components/ui/alert';
import { usePermissions } from '@/hooks/use-permissions';
import { useSession } from '@/hooks/use-session';
import { t } from '@/i18n';
import AppLayout from '@/layouts/app-layout';

export function Splash() {
    return <div className="flex min-h-screen items-center justify-center text-sm text-muted-foreground">{t('loading')}</div>;
}

/** Sin sesión → /login. Con sesión renderiza el layout; la autorización por operación la hace el backend. */
export function RequireAuth() {
    const snap = useSession();
    if (!snap || snap.status === 'UNKNOWN' || snap.status === 'SIGNING_IN') return <Splash />;
    if (snap.status !== 'SIGNED_IN') return <Navigate to="/login" replace />;
    return <AppLayout />;
}

/** Oculta páginas según permisos (pista de UI; el backend responde 403 igualmente). */
export function Gate({ allow, children }: { allow: (p: ReturnType<typeof usePermissions>) => boolean; children: ReactNode }) {
    const p = usePermissions();
    if (!allow(p)) return <Alert variant="destructive">No tienes permisos para ver esta sección.</Alert>;
    return <>{children}</>;
}
