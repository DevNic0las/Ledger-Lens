import { Section } from '@/components/site/Section';

const LIMITATIONS = [
  'A demo tem um único usuário em memória. Não há cadastro, papéis, escopo por cliente nem revogação de credencial.',
  'Fora do link de demo, a credencial fica na memória da aba e recarregar a página volta ao login.',
  'A confiança da sugestão é a declarada pelo modelo e não foi calibrada. O limiar de 0.5 foi escolhido, não medido.',
];

export function LimitationsSection() {
  return (
    <Section id="limitacoes" title="Limitações da demo">
      <ul className="flex list-disc flex-col gap-2 pl-5 text-sm leading-relaxed text-muted-foreground">
        {LIMITATIONS.map((item) => (
          <li key={item}>{item}</li>
        ))}
        <li>
          A importação de extrato por imagem está em desenvolvimento. O envio usa um provedor
          externo de visão; não use extratos reais.
        </li>
      </ul>
    </Section>
  );
}
