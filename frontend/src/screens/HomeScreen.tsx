import { DecisionsSection } from '@/components/home/DecisionsSection';
import { LinksSection } from '@/components/home/LinksSection';
import { ProblemSection } from '@/components/home/ProblemSection';
import { SolutionSection } from '@/components/home/SolutionSection';
import { SuggestionSection } from '@/components/home/SuggestionSection';
import { MarketingLayout } from '@/components/layout/MarketingLayout';
import { InlineCode } from '@/components/site/InlineCode';

// Conteúdo estático: a página não chama a API. Os exemplos de IA vêm do teste manual de 03/12/2026.
export default function HomeScreen() {
  return (
    <MarketingLayout current="home">
      <div className="mx-auto flex max-w-3xl flex-col px-4">
        <section aria-labelledby="home-title" className="flex flex-col gap-5 py-12 sm:py-16">
          <h1
            id="home-title"
            className="text-3xl leading-tight font-semibold tracking-tight text-balance sm:text-4xl"
          >
            Construí um ledger de partidas dobradas para organizar lançamentos de extrato.
          </h1>
          <p className="text-base leading-relaxed text-muted-foreground sm:text-lg">
            O LedgerLens registra débito e crédito, calcula o saldo pelos lançamentos e sugere a
            conta pela descrição. A gravação só acontece quando as somas fecham, e o reenvio com a
            mesma <InlineCode>Idempotency-Key</InlineCode> não duplica o lançamento.
          </p>
        </section>

        <ProblemSection />
        <SolutionSection />
        <SuggestionSection />
        <DecisionsSection />
        <LinksSection />
      </div>
    </MarketingLayout>
  );
}
