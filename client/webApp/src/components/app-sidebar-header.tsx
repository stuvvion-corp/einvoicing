import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Fragment } from 'react';
import { usePageHeaderSlot } from '@/components/page-header-slot';
import { Breadcrumb, BreadcrumbItem, BreadcrumbLink, BreadcrumbList, BreadcrumbPage, BreadcrumbSeparator } from '@/components/ui/breadcrumb';
import { SidebarTrigger } from '@/components/ui/sidebar';
import { cn } from '@/lib/utils';

export type Crumb = { title: string; href: string };

/**
 * Header fijo del contenido: transparente sin scroll; con scroll, fondo translúcido + blur + borde.
 * A la derecha queda el hueco de acciones de página (<HeaderActions>).
 */
export function AppSidebarHeader({ breadcrumbs = [] }: { breadcrumbs?: Crumb[] }) {
    const { setActionsEl } = usePageHeaderSlot();
    const sentinelRef = useRef<HTMLDivElement>(null);
    const [stuck, setStuck] = useState(false);

    useEffect(() => {
        const el = sentinelRef.current;
        if (!el) return;
        const observer = new IntersectionObserver(([entry]) => setStuck(!entry.isIntersecting), { threshold: 0 });
        observer.observe(el);
        return () => observer.disconnect();
    }, []);

    return (
        <>
            <div ref={sentinelRef} aria-hidden className="pointer-events-none absolute inset-x-0 top-0 h-px" />
            <div className="sticky top-0 z-30 shrink-0">
                <header
                    data-stuck={stuck}
                    className={cn(
                        'h-14 shrink-0 border-b transition-[background-color,border-color,backdrop-filter] duration-300 motion-reduce:transition-none',
                        stuck ? 'border-border/50 bg-background/60 backdrop-blur-xl backdrop-saturate-150' : 'border-transparent bg-transparent',
                    )}
                >
                    <div className="mx-auto flex h-full w-full items-center justify-between gap-4 p-4 sm:p-6">
                        <div className="flex min-w-0 items-center gap-2">
                            <SidebarTrigger className="-ml-1" />
                            {breadcrumbs.length > 0 && (
                                <Breadcrumb>
                                    <BreadcrumbList>
                                        {breadcrumbs.map((item, i) => {
                                            const last = i === breadcrumbs.length - 1;
                                            return (
                                                <Fragment key={`${item.title}-${i}`}>
                                                    <BreadcrumbItem>
                                                        {last ? <BreadcrumbPage>{item.title}</BreadcrumbPage> : (
                                                            <BreadcrumbLink asChild><Link to={item.href}>{item.title}</Link></BreadcrumbLink>
                                                        )}
                                                    </BreadcrumbItem>
                                                    {!last && <BreadcrumbSeparator />}
                                                </Fragment>
                                            );
                                        })}
                                    </BreadcrumbList>
                                </Breadcrumb>
                            )}
                        </div>
                        <div ref={setActionsEl} className="flex shrink-0 items-center gap-2" />
                    </div>
                </header>
            </div>
        </>
    );
}
