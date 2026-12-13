import { Outlet, useMatches } from 'react-router-dom';
import type { Crumb } from '@/components/app-sidebar-header';
import AppSidebarLayout from '@/layouts/app/app-sidebar-layout';

/** Los breadcrumbs viven en `handle.crumbs` de cada ruta (equivalente a `Page.layout = { breadcrumbs }`). */
export default function AppLayout() {
    const matches = useMatches();
    const crumbs = [...matches].reverse().find((m) => (m.handle as { crumbs?: Crumb[] } | undefined)?.crumbs)?.handle as { crumbs: Crumb[] } | undefined;
    return <AppSidebarLayout breadcrumbs={crumbs?.crumbs ?? []}><Outlet /></AppSidebarLayout>;
}