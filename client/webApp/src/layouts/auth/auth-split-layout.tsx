import { ArrowUpRight } from 'lucide-react';
import type { ReactNode } from 'react';
import { Link } from 'react-router-dom';
import AppLogo from '@/components/app-logo';
import { t } from '@/i18n';

const bars = [38, 52, 44, 63, 58, 76, 71, 88];

/** Product preview panel (decorative, no real data): a small KPI card and a trend, drawn with tokens only. */
function Preview() {
    return (
        <div aria-hidden className="relative hidden overflow-hidden rounded-2xl border border-border bg-card/60 lg:flex lg:flex-col lg:justify-between">
            <div className="p-10">
                <p className="text-xs font-semibold tracking-[0.2em] text-primary">{t('authTagline')}</p>
                <h2 className="mt-4 max-w-md text-3xl leading-tight font-semibold">{t('authHeadline')}</h2>
            </div>
            <div className="mx-10 mb-10 rotate-[-2deg] rounded-xl border border-border bg-card p-5 shadow-2xl">
                <div className="mb-4 flex items-center justify-between text-sm"><span className="font-medium">{t('authPreviewTitle')}</span><ArrowUpRight className="size-4 text-muted-foreground" /></div>
                <div className="grid grid-cols-3 gap-3 text-xs">
                    {[[t('authPreviewKpi1'), '128', 'text-success'], [t('authPreviewKpi2'), '$42.8k', 'text-primary'], [t('authPreviewKpi3'), '2', 'text-warning']].map(([k, v, c]) => (
                        <div key={k} className="rounded-lg bg-muted p-3"><p className="text-muted-foreground">{k}</p><p className={`mt-1 text-xl font-semibold ${c}`}>{v}</p></div>
                    ))}
                </div>
                <div className="mt-4 flex h-24 items-end gap-2">
                    {bars.map((h, i) => <div key={i} className="flex-1 rounded-sm bg-primary/80" style={{ height: `${h}%`, opacity: 0.45 + i * 0.07 }} />)}
                </div>
                <ul className="mt-4 grid gap-2 text-xs text-muted-foreground">
                    {[t('authPoint1'), t('authPoint2'), t('authPoint3')].map((p) => <li key={p} className="flex items-center gap-2"><span className="size-1.5 rounded-full bg-primary" />{p}</li>)}
                </ul>
            </div>
        </div>
    );
}

/** Split sign-in: form on the left, product preview on the right. Always graphite (the brand's dark surface). */
export default function AuthSplitLayout({ title, description, children }: { title: string; description: string; children: ReactNode }) {
    return (
        <div className="dark min-h-dvh bg-background p-3 text-foreground sm:p-5">
            <div className="mx-auto grid min-h-[calc(100dvh-1.5rem)] max-w-[1440px] gap-5 sm:min-h-[calc(100dvh-2.5rem)] lg:grid-cols-2">
                <main className="flex flex-col px-3 py-4 sm:px-10">
                    <header className="flex h-20 items-center justify-center sm:justify-between">
                        <Link to="/" className="flex items-center">
                            <AppLogo />
                        </Link>
                    </header>

                    <div className="mx-auto flex w-full max-w-md flex-1 flex-col justify-center gap-6 py-10 text-center sm:mx-0 sm:text-left">
                        <div className="flex flex-col items-center space-y-2 sm:items-start">
                            <h1 className="text-4xl leading-tight font-semibold tracking-tight">
                                {title}
                            </h1>

                            <p className="text-balance text-muted-foreground">
                                {description}
                            </p>
                        </div>

                        <div className="w-full text-left">
                            {children}
                        </div>
                    </div>

                    <div className="mt-6 flex flex-col-reverse items-center justify-center gap-2 text-sm text-muted-foreground sm:flex-row sm:justify-between">
                        <p className="text-xs text-muted-foreground">
                            © {new Date().getFullYear()} STUVVION
                        </p>

                        <Link to="/support" className="underline underline-offset-4">
                            {t('needHelp')}
                        </Link>
                    </div>
                </main>
                <Preview />
            </div>
        </div>
    );
}
