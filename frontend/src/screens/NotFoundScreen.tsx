import { MarketingLayout } from '@/components/layout/MarketingLayout';
import { DemoLinks } from '@/components/site/DemoLinks';

export default function NotFoundScreen() {
  return (
    <MarketingLayout current="not-found">
      <section
        aria-labelledby="not-found-title"
        className="mx-auto flex max-w-2xl flex-col gap-4 px-4 py-20 sm:py-28"
      >
        <p className="font-mono text-sm text-emerald-700">404</p>
        <h1
          id="not-found-title"
          className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl"
        >
          Página não encontrada.
        </h1>
        <p className="leading-relaxed text-muted-foreground">
          O endereço não existe. Volte ao início ou abra a demo.
        </p>
        <DemoLinks />
      </section>
    </MarketingLayout>
  );
}
