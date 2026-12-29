import { InlineCode } from '@/components/site/InlineCode';
import { Section } from '@/components/site/Section';

const ENTRIES = [
  { account: 'Mercado', direction: 'Débito', amount: 'R$ 100,00' },
  { account: 'Conta Corrente', direction: 'Crédito', amount: 'R$ 100,00' },
];

export function SolutionSection() {
  return (
    <Section id="solucao" title="Solução">
      <p className="text-base leading-relaxed text-muted-foreground">
        Cada transação tem pelo menos dois lançamentos. Débitos e créditos precisam somar o mesmo
        total. Se não fecham, o domínio recusa antes de gravar.
      </p>
      <p className="text-base leading-relaxed text-muted-foreground">
        O saldo não fica guardado. Ele é calculado a partir dos lançamentos, e os valores são
        inteiros de centavos.
      </p>

      <figure className="flex flex-col gap-3 rounded-lg border p-4">
        <figcaption className="text-sm font-medium">Exemplo de lançamento</figcaption>
        <p className="text-sm text-muted-foreground">
          Descrição: <span className="font-mono text-foreground">Pix para mercado</span>
        </p>
        <div className="overflow-x-auto">
          <table className="w-full text-left text-sm">
            <caption className="sr-only">
              Lançamentos de débito e crédito do exemplo
            </caption>
            <thead className="text-xs text-muted-foreground">
              <tr>
                <th scope="col" className="pr-3 pb-2 font-medium">
                  Conta
                </th>
                <th scope="col" className="pr-3 pb-2 font-medium">
                  Direção
                </th>
                <th scope="col" className="pb-2 text-right font-medium">
                  Valor
                </th>
              </tr>
            </thead>
            <tbody className="divide-y">
              {ENTRIES.map((entry) => (
                <tr key={entry.account}>
                  <th scope="row" className="py-2 pr-3 font-normal">
                    {entry.account}
                  </th>
                  <td className="py-2 pr-3 text-muted-foreground">{entry.direction}</td>
                  <td className="py-2 text-right font-mono tabular-nums">{entry.amount}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
        <p className="text-sm text-muted-foreground">
          Débitos: <span className="font-mono text-foreground">R$ 100,00</span>. Créditos:{' '}
          <span className="font-mono text-foreground">R$ 100,00</span>.
        </p>
        <p className="text-sm leading-relaxed text-muted-foreground">
          Primeiro envio: <InlineCode>201 Created</InlineCode>. Reenvio do mesmo conteúdo com a
          mesma <InlineCode>Idempotency-Key</InlineCode>: <InlineCode>200 OK</InlineCode> com a
          transação original.
        </p>
      </figure>
    </Section>
  );
}
