import { ArchitectureSection } from '@/components/about/ArchitectureSection';
import { LimitationsSection } from '@/components/about/LimitationsSection';
import { MarketingLayout } from '@/components/layout/MarketingLayout';
import { DemoLinks } from '@/components/site/DemoLinks';
import { Section } from '@/components/site/Section';

export default function AboutScreen() {
  return (
    <MarketingLayout current="about">
      <div className="mx-auto flex max-w-3xl flex-col px-4">
        <section aria-labelledby="about-title" className="flex flex-col gap-5 py-12 sm:py-16">
          <p className="text-sm font-medium text-emerald-700">Sobre o projeto</p>
          <h1
            id="about-title"
            className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl"
          >
            Como construí o LedgerLens.
          </h1>
          <p className="text-base leading-relaxed text-muted-foreground sm:text-lg">
            O LedgerLens é um ledger de partidas dobradas com API REST e uma interface em React.
            Organizei o back-end em camadas, mantive as regras contábeis no domínio e deixei a IA
            como apoio, sem autoridade sobre a gravação.
          </p>
        </section>

        <ArchitectureSection />
        <LimitationsSection />

        <Section id="links" title="Links">
          <DemoLinks />
        </Section>
      </div>
    </MarketingLayout>
  );
}
