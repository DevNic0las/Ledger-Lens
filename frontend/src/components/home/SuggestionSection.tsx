import { Section } from '@/components/site/Section';

const MANUAL_RUNS = [
  {
    description: 'supermercado extra compra do mes',
    suggestion: 'Mercado',
    confidence: '0.95',
    result: 'Conta sugerida. A interface mostra 95%.',
  },
  {
    description: 'PIX JOÃO',
    suggestion: null,
    confidence: '0.45',
    result:
      'Sem conta sugerida. A interface mostra 45% e avisa que a confiança está abaixo do limiar.',
  },
];

export function SuggestionSection() {
  return (
    <Section id="ia" title="IA">
      <p className="text-base leading-relaxed text-muted-foreground">
        O modelo recebe a descrição e as contas candidatas, e devolve uma conta com confiança. A
        aplicação valida o id, aplica o limiar de 0.5 e não grava nada. A sugestão só preenche uma
        linha. A pessoa decide se aplica, e o domínio ainda valida débitos e créditos.
      </p>

      <figure className="rounded-lg border">
        <figcaption className="border-b px-4 py-2 text-sm font-medium">
          Saídas do meu teste manual com o modelo em 03/12/2026
        </figcaption>
        <ul className="divide-y">
          {MANUAL_RUNS.map((run) => (
            <li key={run.description} className="flex flex-col gap-2 p-4">
              <p className="font-mono text-sm">{run.description}</p>
              <dl className="grid gap-1 text-sm sm:grid-cols-[7rem_1fr] sm:gap-x-4">
                <dt className="text-muted-foreground">Sugestão</dt>
                <dd>{run.suggestion ?? 'Nenhuma conta'}</dd>
                <dt className="text-muted-foreground">Confiança</dt>
                <dd className="font-mono tabular-nums">{run.confidence}</dd>
                <dt className="text-muted-foreground">Resultado</dt>
                <dd>{run.result}</dd>
              </dl>
            </li>
          ))}
        </ul>
      </figure>

      <p className="text-sm leading-relaxed text-muted-foreground">
        A confiança é a declarada pelo modelo e não foi calibrada. O limiar de 0.5 foi escolhido,
        não medido. Sem chave de API configurada, um sugeridor local por palavras-chave responde
        pelo mesmo contrato.
      </p>
    </Section>
  );
}
