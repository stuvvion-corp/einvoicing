import { useState } from 'react';
import { Link, Navigate } from 'react-router-dom';
import { AuthForm, FormField } from '@/components/auth-parts';
import { Splash } from '@/components/route-guards';
import { Alert } from '@/components/ui/alert';
import { useSession } from '@/hooks/use-session';
import { t } from '@/i18n';
import AuthLayout from '@/layouts/auth-layout';
import { session } from '@/lib/session';

/** Inicio de sesión con la cuenta STUVVION (Management, realm de clientes). Este producto no autentica por sí mismo. */
export default function Login() {
    const snap = useSession();
    const [email, setEmail] = useState('');
    const [password, setPassword] = useState('');

    if (!snap || snap.status === 'UNKNOWN') return <Splash />;
    if (snap.status === 'SIGNED_IN') return <Navigate to="/" replace />;
    const busy = snap.status === 'SIGNING_IN';

    return (
        <AuthLayout title={t('signInTitle')} description={t('signInHint')}>
            {snap.message && <Alert variant="destructive" role="alert">{snap.message}</Alert>}
            <AuthForm
                submitLabel={busy ? t('signingIn') : t('signIn')}
                canSubmit={!busy && email.trim() !== '' && password !== ''}
                onSubmit={async () => { session.signIn(email, password); setPassword(''); }}
            >
                <FormField label={t('email')} value={email} onChange={setEmail} type="email" autoComplete="username" />
                <FormField label={t('password')} value={password} onChange={setPassword} type="password" autoComplete="current-password" />
            </AuthForm>
            <p className="text-sm text-muted-foreground">
                <Link to="/forgot-password" className="underline underline-offset-4">{t('forgotPassword')}</Link>
            </p>
        </AuthLayout>
    );
}
