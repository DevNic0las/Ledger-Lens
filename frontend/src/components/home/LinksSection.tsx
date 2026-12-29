import { DemoLinks } from '@/components/site/DemoLinks';
import { Section } from '@/components/site/Section';

export function LinksSection() {
  return (
    <Section id="links" title="Links">
      <DemoLinks />
      <div className="flex flex-col gap-2 text-sm leading-relaxed text-muted-foreground">
        <p>
          Limitações da demo: um único usuário em memória, sem cadastro, papéis ou escopo por
          cliente.
        </p>
        <p>Importação de extrato por imagem: em desenvolvimento.</p>
      </div>
    </Section>
  );
}
