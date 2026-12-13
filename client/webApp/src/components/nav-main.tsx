import { Link, useLocation } from 'react-router-dom';
import type { LucideIcon } from 'lucide-react';
import { SidebarGroup, SidebarGroupLabel, SidebarMenu, SidebarMenuButton, SidebarMenuItem } from '@/components/ui/sidebar';

export type NavItem = { title: string; to: string; icon: LucideIcon };

export function NavMain({ label, items }: { label: string; items: NavItem[] }) {
    const { pathname } = useLocation();
    if (items.length === 0) return null;
    return (
        <SidebarGroup className="px-2 py-0">
            <SidebarGroupLabel>{label}</SidebarGroupLabel>
            <SidebarMenu>
                {items.map((item) => {
                    const active = item.to === '/' ? pathname === '/' : pathname === item.to || pathname.startsWith(`${item.to}/`);
                    return (
                        <SidebarMenuItem key={item.to}>
                            <SidebarMenuButton asChild isActive={active} tooltip={{ children: item.title }}>
                                <Link to={item.to}>
                                    <item.icon />
                                    <span>{item.title}</span>
                                </Link>
                            </SidebarMenuButton>
                        </SidebarMenuItem>
                    );
                })}
            </SidebarMenu>
        </SidebarGroup>
    );
}