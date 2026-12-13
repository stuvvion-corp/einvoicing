import { useSession } from '@/hooks/use-session';

/**
 * Pistas de UI según el rol de la organización en Management (OWNER administra, MEMBER opera). El backend vuelve a
 * autorizar cada operación: ocultar un botón nunca reemplaza la autorización del servidor.
 */
export function usePermissions() {
    const snap = useSession();
    const owner = snap?.organizationRole === 'OWNER';
    return { owner };
}
