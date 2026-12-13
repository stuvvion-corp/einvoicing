import { ChevronsUpDown, LogOut, Moon, Settings, Sun } from 'lucide-react';
import { Link } from 'react-router-dom';
import { Badge } from '@/components/ui/badge';
import {
    DropdownMenu, DropdownMenuContent, DropdownMenuGroup, DropdownMenuItem, DropdownMenuLabel, DropdownMenuSeparator, DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { SidebarMenu, SidebarMenuButton, SidebarMenuItem, useSidebar } from '@/components/ui/sidebar';
import { useAppearance } from '@/hooks/use-appearance';
import { useIsMobile } from '@/hooks/use-mobile';
import { usePermissions } from '@/hooks/use-permissions';
import { useSession } from '@/hooks/use-session';
import { signOutEverywhere } from '@/lib/sso';

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Nombre visible: displayName > name > given+family > email (parte local) > username (solo si no es un UUID). */
function resolveDisplayName(snap: unknown): string {
    const s = (snap ?? {}) as Record<string, unknown>;
    const str = (k: string) => (typeof s[k] === 'string' && (s[k] as string).trim() ? (s[k] as string).trim() : '');
    const full = [str('givenName') || str('firstName'), str('familyName') || str('lastName')].filter(Boolean).join(' ');
    const email = str('email');
    const username = str('username');
    return (
        str('displayName') ||
        str('fullName') ||
        str('name') ||
        full ||
        (email ? email.split('@')[0] : '') ||
        (username && !UUID_RE.test(username) ? username : '') ||
        ''
    );
}

function initials(name: string): string {
    const parts = name.split(/[\s._-]+/).filter(Boolean);
    if (parts.length === 0) return '?';
    return (parts.length === 1 ? parts[0].slice(0, 2) : parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
}

export function NavUser() {
    const snap = useSession();
    const { owner } = usePermissions();
    const { state } = useSidebar();
    const isMobile = useIsMobile();
    const { theme, toggle } = useAppearance();
    const name = resolveDisplayName(snap) || 'Usuario';
    const roleLabels = owner ? ['Administrador'] : ['Operador'];
    return (
        <SidebarMenu>
            <SidebarMenuItem>
                <DropdownMenu>
                    <SidebarMenuButton asChild size="lg" className="data-[state=open]:bg-sidebar-accent">
                        <DropdownMenuTrigger>
                            <div className="flex size-8 shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-primary to-[color-mix(in_oklch,var(--primary),#f472b6_55%)] text-xs font-semibold uppercase text-primary-foreground">{initials(name)}</div>
                            <div className="grid flex-1 text-left text-sm leading-tight">
                                <span className="truncate font-medium">{name}</span>
                                <span className="truncate text-xs text-muted-foreground">{roleLabels.join(', ') || 'Colaborador'}</span>
                            </div>
                            <ChevronsUpDown className="ml-auto size-4" />
                        </DropdownMenuTrigger>
                    </SidebarMenuButton>
                    <DropdownMenuContent className="w-(--radix-dropdown-menu-trigger-width) min-w-56 rounded-lg" align="end" side={isMobile ? 'bottom' : state === 'collapsed' ? 'left' : 'bottom'}>
                        <DropdownMenuGroup>
                            <DropdownMenuLabel className="space-y-1">
                                <div className="truncate text-sm font-medium">{name}</div>
                                <div className="flex flex-wrap gap-1">
                                    {roleLabels.length === 0
                                        ? <span className="text-xs text-muted-foreground">Colaborador</span>
                                        : roleLabels.map((r) => <Badge key={r} variant="secondary">{r}</Badge>)}
                                </div>
                            </DropdownMenuLabel>
                        </DropdownMenuGroup>
                        <DropdownMenuSeparator />
                        <DropdownMenuItem asChild><Link to="/settings/appearance"><Settings />Ajustes</Link></DropdownMenuItem>
                        <DropdownMenuItem onClick={toggle}>{theme === 'dark' ? <Sun /> : <Moon />}{theme === 'dark' ? 'Tema claro' : 'Tema oscuro'}</DropdownMenuItem>
                        <DropdownMenuItem onClick={() => void signOutEverywhere()}><LogOut />Cerrar sesión</DropdownMenuItem>
                    </DropdownMenuContent>
                </DropdownMenu>
            </SidebarMenuItem>
        </SidebarMenu>
    );
}