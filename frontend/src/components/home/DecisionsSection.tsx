import type { ReactNode } from 'react';

import { InlineCode } from '@/components/site/InlineCode';
import { Section } from '@/components/site/Section';

const DECISIONS: Array<{ title: string; body: ReactNode }> = [
  {
    title: 'Regras contábeis no domínio',
    body: (
      <>
        <InlineCode>Transaction</InlineCode> recusa menos de dois lançamentos e débitos diferentes
        de créditos. O domínio recusa antes de o repositório gravar.
      </>
    ),
  },
  {
    title: 'Saldo derivado, sem coluna de saldo',
    body: (
      <>
        <InlineCode>JdbcLedgerRepository</InlineCode> soma os lançamentos com sinal. Sem coluna de
        saldo, não há dois números para sincronizar.
      </>
    ),
  },
  {
    title: 'Idempotência decidida pelo banco',
    body: (
      <>
        <InlineCode>Idempotency-Key</InlineCode> única e{' '}
        <InlineCode>ON CONFLICT DO NOTHING</InlineCode>. Reenviar o mesmo conteúdo devolve a
        transação original; mudar o conteúdo retorna 409.
      </>
    ),
  },
  {
    title: 'IA sem autoridade sobre o dinheiro',
    body: (
      <>
        O id do modelo é validado contra as candidatas e o limiar de 0.5 é aplicado na aplicação. A
        sugestão não grava nada.
      </>
    ),
  },
];

export function DecisionsSection() {
  return (
    <Section id="decisoes" title="Decisões técnicas">
      <ol className="flex list-decimal flex-col gap-5 pl-5">
        {DECISIONS.map((decision) => (
          <li key={decision.title} className="flex flex-col gap-1.5 pl-1">
            <h3 className="text-base font-semibold">{decision.title}</h3>
            <p className="text-sm leading-relaxed text-muted-foreground">{decision.body}</p>
          </li>
        ))}
      </ol>
    </Section>
  );
}
