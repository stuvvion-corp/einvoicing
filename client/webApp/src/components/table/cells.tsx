import type { ReactNode } from 'react';

export function NameCell({ title, subtitle }: { title: string; subtitle?: string | null }) {
    return (
        <div className="min-w-0">
            <div className="truncate font-medium">{title}</div>
            {subtitle && <div className="truncate font-mono text-xs text-muted-foreground">{subtitle}</div>}
        </div>
    );
}
export const Muted = ({ children }: { children: ReactNode }) => <span className="text-sm text-muted-foreground">{children}</span>;
export const Actions = ({ children }: { children: ReactNode }) => <div className="flex justify-end gap-2 whitespace-nowrap">{children}</div>;
