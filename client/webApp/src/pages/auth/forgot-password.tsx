import { useState } from 'react';
import { AuthForm, BackToLogin, FormField } from '@/components/auth-parts';
import { t } from '@/i18n';
import AuthLayout from '@/layouts/auth-layout';
import { publicCall, session } from '@/lib/session';

export default function ForgotPassword() {
    const [email, setEmail] = useState('');
    return (
        <AuthLayout title={t('forgotTitle')} description={t('forgotHint')}>
            <AuthForm submitLabel={t('sendLink')} canSubmit={email.trim() !== ''} onSubmit={async () => {
                // Customer realm of Management; the answer is generic either way.
                await publicCall((done) => session.forgotPassword(email, done)).catch(() => undefined);
                return t('forgotSent'); // generic on purpose: never reveals whether the account exists
            }}>
                <FormField label={t('email')} value={email} onChange={setEmail} type="email" autoComplete="username" />
            </AuthForm>
            <BackToLogin />
        </AuthLayout>
    );
}
