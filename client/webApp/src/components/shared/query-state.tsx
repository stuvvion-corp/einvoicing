import type { ReactNode } from 'react';
import { Alert } from '@/components/ui/alert';
import { Button } from '@/components/ui/button';
import { Skeleton } from '@/components/ui/skeleton';

type Props = { loading: boolean; error: string | null; onRetry?: () => void; children: ReactNode };

/** Estados de carga y error uniformes; el estado vacío lo resuelve DataTable (emptyState). */
export function QueryState({ loading, error, onRetry, children }: Props) {
    if (loading) {
        return (
            <div className="space-y-2" aria-busy="true">
                <Skeleton className="h-10 w-full" /><Skeleton className="h-10 w-full" /><Skeleton className="h-10 w-3/4" />
            </div>
        );
    }
    if (error) {
        return (
            <Alert variant="destructive" className="flex items-center justify-between gap-3">
                <span>{error}</span>
                {onRetry && <Button size="sm" variant="outline" onClick={onRetry}>Reintentar</Button>}
            </Alert>
        );
    }
    return <>{children}</>;
}