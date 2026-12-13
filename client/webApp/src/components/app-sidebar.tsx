import { BookOpen, Building2, FilePlus2, FileText, Home, Users as UsersIcon } from 'lucide-react';
import { Link } from 'react-router-dom';
import AppLogo from '@/components/app-logo';
import { NavMain, type NavItem } from '@/components/nav-main';
import { NavUser } from '@/components/nav-user';
import { Sidebar, SidebarContent, SidebarFooter, SidebarHeader, SidebarMenu, SidebarMenuButton, SidebarMenuItem } from '@/components/ui/sidebar';

export function AppSidebar() {
    const billing: NavItem[] = [
        { title: 'Inicio', to: '/', icon: Home },
        { title: 'Nueva factura', to: '/invoices/new', icon: FilePlus2 },
        { title: 'Comprobantes', to: '/documents', icon: FileText },
    ];
    const data: NavItem[] = [
        { title: 'Contactos', to: '/contacts', icon: UsersIcon },
        { title: 'Catálogo', to: '/catalog', icon: BookOpen },
        { title: 'Emisores', to: '/issuers', icon: Building2 },
    ];
    return (
        <Sidebar collapsible="icon" variant="sidebar">
            <SidebarHeader>
                <SidebarMenu>
                    <SidebarMenuItem>
                        <SidebarMenuButton size="lg" asChild>
                            <Link to="/">
                                <AppLogo />
                            </Link>
                        </SidebarMenuButton>
                    </SidebarMenuItem>
                </SidebarMenu>
            </SidebarHeader>
            <SidebarContent>
                <NavMain label="Facturación" items={billing} />
                <NavMain label="Datos" items={data} />
            </SidebarContent>
            <SidebarFooter><NavUser /></SidebarFooter>
        </Sidebar>
    );
}
