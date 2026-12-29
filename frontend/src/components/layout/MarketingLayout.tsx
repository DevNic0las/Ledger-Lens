import type { ReactNode } from 'react';

import { SiteFooter } from '@/components/layout/SiteFooter';
import { SiteHeader, type SiteSection } from '@/components/layout/SiteHeader';

/**
 * Casca das páginas públicas (home, sobre e 404): skip link, header, `<main>` focável
 * para troca de rota e footer. O layout não conhece dados nem estado de negócio.
 */
export function MarketingLayout({
  current,
  children,
}: {
  current: SiteSection;
  children: ReactNode;
}) {
  return (
    <div className="flex min-h-dvh flex-col bg-background">
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:fixed focus:top-4 focus:left-4 focus:z-50 focus:rounded-lg focus:bg-background focus:px-4 focus:py-2 focus:text-sm focus:font-medium focus:shadow-lg focus:ring-2 focus:ring-ring focus:outline-none"
      >
        Pular para o conteúdo
      </a>
      <SiteHeader current={current} />
      <main id="main-content" tabIndex={-1} className="flex-1 outline-none">
        {children}
      </main>
      <SiteFooter />
    </div>
  );
}
