import { useEffect, useRef, useState } from 'react';
import { Menu, X } from 'lucide-react';

import { SiteLink } from '@/components/SiteLink';
import { buttonVariants } from '@/components/ui/button';
import { REPOSITORY_URL } from '@/lib/links';
import { QUIET_LINK_CLASS } from '@/lib/linkStyles';
import { cn } from '@/lib/utils';
import { DEMO_ENTRY_PATH } from '@/routes';

export type SiteSection = 'home' | 'about' | 'not-found';

type NavItem = { label: string; href: string; current?: boolean };

const ITEMS: Record<SiteSection, NavItem[]> = {
  home: [{ label: 'Sobre', href: '/sobre' }],
  about: [
    { label: 'Início', href: '/' },
    { label: 'Sobre', href: '/sobre', current: true },
  ],
  'not-found': [
    { label: 'Início', href: '/' },
    { label: 'Sobre', href: '/sobre' },
  ],
};

const LINK_CLASS = `rounded-sm text-sm text-muted-foreground ${QUIET_LINK_CLASS}`;

/**
 * Cabeçalho das páginas públicas. No desktop mostra os links inline. No mobile, um botão
 * com `aria-expanded`/`aria-controls` abre um painel no fluxo, fechável por Escape com o
 * foco de volta ao botão. O botão de demo leva a `/app?demo=1`, que faz a entrada direta.
 */
export function SiteHeader({ current }: { current: SiteSection }) {
  const [open, setOpen] = useState(false);
  const menuButtonRef = useRef<HTMLButtonElement>(null);
  const items = ITEMS[current];

  useEffect(() => {
    if (!open) {
      return;
    }
    function handleKeyDown(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setOpen(false);
        menuButtonRef.current?.focus();
      }
    }
    document.addEventListener('keydown', handleKeyDown);
    return () => document.removeEventListener('keydown', handleKeyDown);
  }, [open]);

  return (
    <header className="sticky top-0 z-40 border-b bg-background">
      <div className="mx-auto flex h-14 max-w-3xl items-center justify-between gap-4 px-4">
        <SiteLink
          href="/"
          className="rounded-sm text-sm font-semibold tracking-tight focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/60"
        >
          LedgerLens
        </SiteLink>

        <div className="flex items-center gap-2">
          <nav aria-label="Navegação principal" className="hidden items-center gap-5 md:flex">
            {items.map((item) => (
              <SiteLink
                key={item.href}
                href={item.href}
                aria-current={item.current ? 'page' : undefined}
                className={cn(LINK_CLASS, item.current && 'text-foreground')}
              >
                {item.label}
              </SiteLink>
            ))}
            <a
              href={REPOSITORY_URL}
              target="_blank"
              rel="noreferrer"
              className={LINK_CLASS}
            >
              GitHub
            </a>
          </nav>

          <SiteLink
            href={DEMO_ENTRY_PATH}
            className={cn(buttonVariants({ size: 'sm' }), 'h-9 px-3')}
          >
            Abrir demo
          </SiteLink>

          <button
            ref={menuButtonRef}
            type="button"
            className={cn(buttonVariants({ variant: 'ghost', size: 'icon' }), 'md:hidden')}
            aria-label={open ? 'Fechar menu' : 'Abrir menu'}
            aria-expanded={open}
            aria-controls="mobile-nav"
            onClick={() => setOpen((value) => !value)}
          >
            {open ? (
              <X aria-hidden="true" className="size-5" />
            ) : (
              <Menu aria-hidden="true" className="size-5" />
            )}
          </button>
        </div>
      </div>

      <nav
        id="mobile-nav"
        aria-label="Navegação principal no celular"
        hidden={!open}
        className="border-t bg-background md:hidden"
      >
        <div className="mx-auto flex max-w-3xl flex-col px-4 py-2">
          {items.map((item) => (
            <SiteLink
              key={item.href}
              href={item.href}
              aria-current={item.current ? 'page' : undefined}
              onClick={() => setOpen(false)}
              className={cn(
                'flex min-h-11 items-center border-b border-border/60 text-sm',
                QUIET_LINK_CLASS,
                item.current ? 'text-foreground' : 'text-muted-foreground',
              )}
            >
              {item.label}
            </SiteLink>
          ))}
          <a
            href={REPOSITORY_URL}
            target="_blank"
            rel="noreferrer"
            onClick={() => setOpen(false)}
            className={cn(
              'flex min-h-11 items-center border-b border-border/60 text-sm text-muted-foreground',
              QUIET_LINK_CLASS,
            )}
          >
            GitHub
          </a>
        </div>
      </nav>
    </header>
  );
}
