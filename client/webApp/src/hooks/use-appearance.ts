import { useCallback, useEffect, useState } from 'react';

export type Appearance = 'light' | 'dark' | 'system';
const KEY = 'stuvvion.theme'; // preferencia visual, no sensible
const mq = () => window.matchMedia('(prefers-color-scheme: dark)');

function stored(): Appearance {
  try { const v = localStorage.getItem(KEY); if (v === 'light' || v === 'dark' || v === 'system') return v; } catch { /* sin storage */ }
  return 'dark';
}
const apply = (a: Appearance) => document.documentElement.classList.toggle('dark', a === 'dark' || (a === 'system' && mq().matches));

export function useAppearance() {
  const [appearance, set] = useState<Appearance>(stored);
  useEffect(() => {
    apply(appearance);
    try { localStorage.setItem(KEY, appearance); } catch { /* ignorar */ }
    if (appearance !== 'system') return;
    const m = mq(); const on = () => apply('system');
    m.addEventListener('change', on); return () => m.removeEventListener('change', on);
  }, [appearance]);
  const theme: 'light' | 'dark' = appearance === 'dark' || (appearance === 'system' && mq().matches) ? 'dark' : 'light';
  const toggle = useCallback(() => set(theme === 'dark' ? 'light' : 'dark'), [theme]);
  return { appearance, setAppearance: set, theme, toggle };
}
