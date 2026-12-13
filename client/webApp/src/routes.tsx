import { createBrowserRouter, Navigate } from 'react-router-dom';
import { RequireAuth } from '@/components/route-guards';
import SettingsLayout from '@/layouts/settings/layout';
import ForgotPassword from '@/pages/auth/forgot-password';
import Login from '@/pages/auth/login';
import ResetPassword from '@/pages/auth/reset-password';
import Catalog from '@/pages/directory/catalog';
import Contacts from '@/pages/directory/contacts';
import Issuers from '@/pages/directory/issuers';
import DocumentDetail from '@/pages/documents/detail';
import Documents from '@/pages/documents/index';
import Home from '@/pages/home';
import NewInvoice from '@/pages/invoices/new';
import AppearancePage from '@/pages/settings/appearance';

const crumbs = (...c: Array<[string, string]>) => ({ crumbs: c.map(([title, href]) => ({ title, href })) });

export const router = createBrowserRouter(
    [
        { path: '/login', element: <Login /> },
        { path: '/forgot-password', element: <ForgotPassword /> },
        { path: '/reset-password', element: <ResetPassword /> },
        {
            element: <RequireAuth />,
            children: [
                { path: '/', element: <Home />, handle: crumbs(['Inicio', '/']) },
                { path: '/invoices/new', element: <NewInvoice />, handle: crumbs(['Nueva factura', '/invoices/new']) },
                { path: '/documents', element: <Documents />, handle: crumbs(['Comprobantes', '/documents']) },
                { path: '/documents/:id', element: <DocumentDetail />, handle: crumbs(['Comprobantes', '/documents'], ['Detalle', '/documents']) },
                { path: '/contacts', element: <Contacts />, handle: crumbs(['Contactos', '/contacts']) },
                { path: '/catalog', element: <Catalog />, handle: crumbs(['Catálogo', '/catalog']) },
                { path: '/issuers', element: <Issuers />, handle: crumbs(['Emisores', '/issuers']) },
                {
                    path: '/settings', element: <SettingsLayout />, handle: crumbs(['Ajustes', '/settings/appearance']),
                    children: [
                        { index: true, element: <Navigate to="appearance" replace /> },
                        { path: 'appearance', element: <AppearancePage /> },
                    ],
                },
                { path: '*', element: <p className="text-sm text-muted-foreground">Página no encontrada</p> },
            ],
        },
    ],
    { future: { v7_relativeSplatPath: true, v7_fetcherPersist: true, v7_normalizeFormMethod: true, v7_partialHydration: true, v7_skipActionErrorRevalidation: true } },
);
