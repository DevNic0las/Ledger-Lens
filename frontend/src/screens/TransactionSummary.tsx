import type { Transaction } from '@/types';
import { Badge } from '@/components/ui/badge';
import { formatCents, formatDirection, formatInstant } from '@/lib/format';

/**
 * Resumo de uma transação, usado no feedback do POST (201/200) e no extrato.
 * Os lançamentos aparecem na ordem recebida — o contrato (§4) diz que a ordem não é
 * significativa, então o front não reordena nem recalcula nada.
 */
export function TransactionSummary({
  transaction,
  accountName,
  dense = false,
}: {
  transaction: Transaction;
  accountName?: (accountId: string) => string | undefined;
  dense?: boolean;
}) {
  return (
    <div className="flex flex-col gap-2">
      <dl className="grid grid-cols-[auto_1fr] gap-x-3 gap-y-1 text-sm">
        <dt className="text-muted-foreground">Descrição</dt>
        <dd className="font-medium break-words">{transaction.description}</dd>
        <dt className="text-muted-foreground">Data</dt>
        <dd>{formatInstant(transaction.occurredAt)}</dd>
        {!dense && (
          <>
            <dt className="text-muted-foreground">Id</dt>
            <dd className="font-mono text-xs break-all">{transaction.id}</dd>
          </>
        )}
      </dl>

      {transaction.entries.length === 0 ? (
        <p className="text-sm text-muted-foreground">Sem lançamentos na resposta.</p>
      ) : (
        <ul className="flex flex-col gap-1">
          {transaction.entries.map((entry) => (
            <li key={entry.id} className="flex flex-wrap items-center gap-2 text-sm">
              <Badge variant={entry.direction === 'DEBIT' ? 'default' : 'secondary'}>
                {formatDirection(entry.direction)}
              </Badge>
              <span className="min-w-0 flex-1 truncate">
                {accountName?.(entry.accountId) ?? (
                  <span className="font-mono text-xs">{entry.accountId}</span>
                )}
              </span>
              <span className="font-mono tabular-nums">{formatCents(entry.amountCents)}</span>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
