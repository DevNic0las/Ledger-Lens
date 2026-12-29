import { SiteLink } from '@/components/SiteLink';
import { buttonVariants } from '@/components/ui/button';
import { cn } from '@/lib/utils';
import { REPOSITORY_URL } from '@/lib/links';
import { DEMO_ENTRY_PATH } from '@/routes';

export function DemoLinks() {
  return (
    <div className="flex flex-wrap gap-3">
      <SiteLink
        href={DEMO_ENTRY_PATH}
        className={cn(buttonVariants({ size: 'lg' }), 'h-10 px-4')}
      >
        Abrir demo
      </SiteLink>
      <a
        href={REPOSITORY_URL}
        target="_blank"
        rel="noreferrer"
        className={cn(buttonVariants({ variant: 'outline', size: 'lg' }), 'h-10 px-4')}
      >
        Código no GitHub
      </a>
    </div>
  );
}
