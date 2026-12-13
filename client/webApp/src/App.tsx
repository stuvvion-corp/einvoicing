import { useEffect } from 'react';
import { RouterProvider } from 'react-router-dom';
import { Ambient } from '@/components/ambient';
import { Toaster } from '@/components/ui/sonner';
import { useAppearance } from '@/hooks/use-appearance';
import { startIdleWatch } from '@/lib/idle';
import { startWithSharedSession } from '@/lib/sso';
import { router } from '@/routes';

export function App() {
    useAppearance();
    useEffect(() => {
        const stopShared = startWithSharedSession();
        const stopIdle = startIdleWatch();
        return () => { stopShared(); stopIdle(); };
    }, []);
    return (
        <>
            <Ambient />
            <RouterProvider router={router} future={{ v7_startTransition: true }} />
            <Toaster />
        </>
    );
}