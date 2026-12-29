import type { AnchorHTMLAttributes, MouseEvent } from 'react';
import { navigateTo } from '@/state/router';

type SiteLinkProps = AnchorHTMLAttributes<HTMLAnchorElement> & { href: string };

/**
 * Link de navegação do site. Continua sendo um `<a href>` de verdade: o navegador abre em
 * nova aba com Ctrl/Cmd/clique do meio, e o leitor de tela enxerga um link. Só o clique
 * simples em caminho interno é interceptado para trocar a rota sem recarregar a página.
 */
export function SiteLink({ href, onClick, target, download, ...props }: SiteLinkProps) {
  function handleClick(event: MouseEvent<HTMLAnchorElement>) {
    onClick?.(event);
    if (event.defaultPrevented) {
      return;
    }
    if (event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
      return;
    }
    if (download !== undefined || (target !== undefined && target !== '_self')) {
      return;
    }
    if (!href.startsWith('/') || href.startsWith('//')) {
      return;
    }
    event.preventDefault();
    navigateTo(href);
  }

  return <a href={href} target={target} download={download} onClick={handleClick} {...props} />;
}
