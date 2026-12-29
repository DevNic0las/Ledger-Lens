import { SiteLink } from '@/components/SiteLink';
import { REPOSITORY_URL } from '@/lib/links';
import { QUIET_LINK_CLASS } from '@/lib/linkStyles';
import { DEMO_ENTRY_PATH } from '@/routes';

export function SiteFooter() {
  return (
    <footer className="border-t">
      <div className="mx-auto flex max-w-3xl flex-col gap-4 px-4 py-8 text-sm text-muted-foreground sm:flex-row sm:items-center sm:justify-between">
        <div className="flex flex-col gap-1">
          <p className="font-medium text-foreground">LedgerLens</p>
          <p>Projeto de demonstração. Não envie dados financeiros reais.</p>
        </div>
        <nav aria-label="Links do rodapé" className="flex flex-wrap gap-4">
          <SiteLink href="/" className={QUIET_LINK_CLASS}>
            Início
          </SiteLink>
          <SiteLink href="/sobre" className={QUIET_LINK_CLASS}>
            Sobre
          </SiteLink>
          <SiteLink href={DEMO_ENTRY_PATH} className={QUIET_LINK_CLASS}>
            Demo
          </SiteLink>
          <a
            href={REPOSITORY_URL}
            target="_blank"
            rel="noreferrer"
            className={QUIET_LINK_CLASS}
          >
            GitHub
          </a>
        </nav>
      </div>
    </footer>
  );
}
