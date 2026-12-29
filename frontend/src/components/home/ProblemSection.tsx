import { Section } from '@/components/site/Section';

const EXAMPLES = ['PIX JOÃO', 'Boleto', 'Compra no cartão'];

export function ProblemSection() {
  return (
    <Section id="problema" title="Problema">
      <p className="text-base leading-relaxed text-muted-foreground">
        Descrições como PIX JOÃO, Boleto e Compra no cartão não dizem a conta contábil. Sem uma
        regra, cada lançamento do extrato precisa ser classificado à mão.
      </p>
      <figure className="rounded-lg border">
        <figcaption className="border-b px-4 py-2 text-sm font-medium">
          Exemplos de descrição sem conta definida
        </figcaption>
        <ul className="divide-y">
          {EXAMPLES.map((example) => (
            <li
              key={example}
              className="flex flex-wrap items-baseline justify-between gap-2 px-4 py-2.5 text-sm"
            >
              <span className="font-mono">{example}</span>
              <span className="text-muted-foreground">conta?</span>
            </li>
          ))}
        </ul>
      </figure>
      <p className="text-base leading-relaxed text-muted-foreground">
        Saldo guardado em uma coluna separada também pode divergir dos lançamentos.
      </p>
    </Section>
  );
}
