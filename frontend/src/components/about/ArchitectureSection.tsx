import { Section } from '@/components/site/Section';

const LAYERS = [
  {
    name: 'Domínio',
    body: 'Java puro, sem Spring, SQL ou persistência. Regras de saldo e balanço, e as portas de repositório e de sugestão.',
  },
  {
    name: 'Aplicação',
    body: 'Orquestra os casos de uso e depende só do domínio.',
  },
  {
    name: 'Infraestrutura',
    body: 'Spring Boot, JDBC, PostgreSQL, Flyway e o adaptador de IA implementam as portas definidas pelo domínio.',
  },
  {
    name: 'API',
    body: 'Os controllers HTTP traduzem requisições em comandos e erros do domínio em respostas RFC 9457. Não contêm regra de negócio.',
  },
];

export function ArchitectureSection() {
  return (
    <Section id="arquitetura" title="Arquitetura">
      <p className="text-base leading-relaxed text-muted-foreground">
        Organizei o back-end em quatro camadas. As dependências apontam para dentro: o domínio não
        conhece Spring, banco nem HTTP.
      </p>
      <dl className="divide-y rounded-lg border">
        {LAYERS.map((layer) => (
          <div key={layer.name} className="grid gap-1 px-4 py-3 sm:grid-cols-[8rem_1fr] sm:gap-4">
            <dt className="text-sm font-medium">{layer.name}</dt>
            <dd className="text-sm leading-relaxed text-muted-foreground">{layer.body}</dd>
          </div>
        ))}
      </dl>
      <p className="text-base leading-relaxed text-muted-foreground">
        A interface em React 19, Vite, TypeScript strict, Tailwind 4 e shadcn/Base UI consome a API.
        A lógica de dinheiro, idempotência e revisão fica fora do JSX.
      </p>
      <p className="text-sm leading-relaxed text-muted-foreground">
        Os testes de integração do back-end usam PostgreSQL via Testcontainers. O front tem testes
        unitários de dinheiro, idempotência, feedback e revisão de extrato.
      </p>
    </Section>
  );
}
