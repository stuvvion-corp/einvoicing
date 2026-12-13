import type { ReactNode } from 'react';
import { SidebarProvider } from '@/components/ui/sidebar';
import { TooltipProvider } from '@/components/ui/tooltip';

export function AppShell({ children }: { children: ReactNode }) {
    return (
        <TooltipProvider delayDuration={0}>
            <SidebarProvider defaultOpen>{children}</SidebarProvider>
        </TooltipProvider>
    );
}