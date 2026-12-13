import type { ReactNode } from 'react';
import { HeaderActions } from '@/components/page-header-slot';

/** Cabecera de página: título y descripción en el contenido; acciones en el header fijo (HeaderActions). */
export function PageHeader({ title, description, actions }: { title: string; description?: string; actions?: ReactNode }) {
    return (
        <>
            {actions && <HeaderActions>{actions}</HeaderActions>}
            <div>
                <h1 className="text-2xl font-bold tracking-tight">{title}</h1>
                {description && <p className="text-sm text-muted-foreground">{description}</p>}
            </div>
        </>
    );
}