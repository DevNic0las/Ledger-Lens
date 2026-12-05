/** Formatação só na exibição. Dinheiro trafega como long de centavos e aqui vira texto. */

export function formatCents(cents: number): string {
  const formatted = new Intl.NumberFormat('pt-BR', {
    style: 'currency',
    currency: 'BRL',
  }).format(cents / 100);
  return formatted.replace(/\u00a0/g, ' ');
}

const dateFormatter = new Intl.DateTimeFormat('pt-BR', {
  day: '2-digit',
  month: '2-digit',
  year: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
});

export function formatInstant(iso: string): string {
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) {
    return iso;
  }
  return dateFormatter.format(date);
}

export function formatConfidence(confidence: number): string {
  return `${Math.round(confidence * 100)}%`;
}
