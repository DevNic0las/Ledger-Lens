import { useEffect, useMemo, useRef, useState, type DragEvent } from 'react';
import { IMPORT_MAX_FILE_BYTES, importStatement, isImportContentType } from '@/api';
import { ApiError } from '@/errors';
import { buildStatementCsv } from '@/lib/csv';
import { formatCents, formatSignedCents } from '@/lib/format';
import { parseCentsOrNull } from '@/lib/money';
import { Badge } from '@/components/ui/badge';
import { Button } from '@/components/ui/button';
import {
  Card,
  CardContent,
  CardDescription,
  CardHeader,
  CardTitle,
} from '@/components/ui/card';
import { Input } from '@/components/ui/input';
import { Label } from '@/components/ui/label';
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select';
import { Skeleton } from '@/components/ui/skeleton';
import {
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableHeader,
  TableRow,
} from '@/components/ui/table';
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert';
import {
  importBadgeLabel,
  importErrorFeedback,
  type ImportFeedback,
} from '@/state/importFeedback';
import {
  conferenceStatus,
  computeTotals,
  createLine,
  linesFromResponse,
  type FormLine,
} from '@/state/importReview';
import type { ImportLineType } from '@/types';

const TYPE_ITEMS: Array<{ value: ImportLineType; label: string }> = [
  { value: 'INCOME', label: 'Entrada' },
  { value: 'EXPENSE', label: 'Saída' },
];

/** Imagem fictícia versionada em `public/` para demonstrar a importação sem extrato real. */
const SAMPLE_IMAGE_URL = `${import.meta.env.BASE_URL}extrato-exemplo.png`;

/**
 * Tela de importação de extrato por imagem (§6.7). A imagem e as linhas vivem SÓ na
 * memória do componente: nada vai para localStorage/sessionStorage/IndexedDB, e nada do
 * conteúdo financeiro é logado.
 */
export function ImportScreen() {
  const [file, setFile] = useState<File | null>(null);
  const [lines, setLines] = useState<FormLine[]>([]);
  const [uploading, setUploading] = useState(false);
  const [elapsedSeconds, setElapsedSeconds] = useState(0);
  const [feedback, setFeedback] = useState<ImportFeedback | null>(null);
  const [fileError, setFileError] = useState<string | null>(null);
  const [saldoInicialText, setSaldoInicialText] = useState('');
  const [saldoFinalText, setSaldoFinalText] = useState('');
  const [includeHeader, setIncludeHeader] = useState(true);
  const [dragging, setDragging] = useState(false);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const totals = useMemo(() => computeTotals(lines), [lines]);
  const conference = useMemo(
    () =>
      conferenceStatus(lines, parseCentsOrNull(saldoInicialText), parseCentsOrNull(saldoFinalText)),
    [lines, saldoInicialText, saldoFinalText],
  );

  // Mensagem de progresso viva enquanto a leitura acontece (~10 s no contrato).
  useEffect(() => {
    if (!uploading) {
      return;
    }
    const startedAt = Date.now();
    setElapsedSeconds(0);
    const timer = setInterval(() => {
      setElapsedSeconds(Math.floor((Date.now() - startedAt) / 1000));
    }, 1000);
    return () => clearInterval(timer);
  }, [uploading]);

  /** Validação do cliente antes de qualquer rede: tipo e tamanho (§6.7). */
  function acceptFile(candidate: File): boolean {
    if (!isImportContentType(candidate.type)) {
      setFileError('Só são aceitas imagens PNG, JPEG ou WebP.');
      return false;
    }
    if (candidate.size > IMPORT_MAX_FILE_BYTES) {
      setFileError('A imagem passou de 5 MB. Envie um print menor ou comprima o arquivo.');
      return false;
    }
    setFileError(null);
    setFeedback(null);
    setFile(candidate);
    return true;
  }

  async function submit(candidate: File) {
    if (uploading) {
      return;
    }
    const saldoInicialCents = parseCentsOrNull(saldoInicialText);
    const saldoFinalCents = parseCentsOrNull(saldoFinalText);
    if (saldoInicialText.trim() !== '' && saldoInicialCents === null) {
      setFileError('Saldo inicial inválido: use o formato 1.234,56.');
      return;
    }
    if (saldoFinalText.trim() !== '' && saldoFinalCents === null) {
      setFileError('Saldo final inválido: use o formato 1.234,56.');
      return;
    }

    setUploading(true);
    setFeedback(null);
    setFileError(null);
    try {
      const response = await importStatement(candidate, {
        saldoInicialCents: saldoInicialCents ?? undefined,
        saldoFinalCents: saldoFinalCents ?? undefined,
      });
      setLines(linesFromResponse(response));
      setFile(null);
    } catch (error) {
      const apiError = error instanceof ApiError ? error : null;
      setFeedback(
        importErrorFeedback(apiError?.status ?? null, apiError?.problem ?? null),
      );
    } finally {
      setUploading(false);
    }
  }

  async function handleSample() {
    if (uploading) {
      return;
    }
    try {
      const response = await fetch(SAMPLE_IMAGE_URL);
      if (!response.ok) {
        throw new Error(`amostra indisponível (${response.status})`);
      }
      const blob = await response.blob();
      const sample = new File([blob], 'extrato-exemplo.png', { type: 'image/png' });
      if (acceptFile(sample)) {
        await submit(sample);
      }
    } catch {
      setFileError('Não foi possível carregar a imagem de exemplo.');
    }
  }

  function handleDrop(event: DragEvent<HTMLDivElement>) {
    event.preventDefault();
    setDragging(false);
    if (uploading) {
      return;
    }
    const dropped = event.dataTransfer.files[0];
    if (dropped !== undefined && acceptFile(dropped)) {
      void submit(dropped);
    }
  }

  function updateLine(key: string, patch: Partial<FormLine>) {
    setLines((current) =>
      current.map((line) => (line.key === key ? { ...line, ...patch } : line)),
    );
  }

  function downloadCsv() {
    const csv = buildStatementCsv(
      lines.map((line) => ({
        date: line.date,
        description: line.description,
        amountCents: line.amountCents,
        type: line.type,
      })),
      { header: includeHeader },
    );
    const blob = new Blob([csv], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = 'extrato.csv';
    anchor.click();
    URL.revokeObjectURL(url);
  }

  const hasLines = lines.length > 0;

  return (
    <Card>
      <CardHeader>
        <CardTitle>Importar extrato</CardTitle>
        <CardDescription>
          Envie um print do extrato, revise as linhas lidas e exporte em CSV. Nada é gravado no
          backend — a leitura é stateless.
        </CardDescription>
      </CardHeader>
      <CardContent>
        <div className="flex flex-col gap-4">
          <Alert>
            <AlertTitle>Demonstração: não envie extratos reais.</AlertTitle>
            <AlertDescription>
              A imagem é lida por um modelo de visão de um provedor externo. Use a imagem de
              exemplo ou um print com dados fictícios.
            </AlertDescription>
          </Alert>

          <div
            className={`flex flex-col items-center gap-3 rounded-lg border border-dashed p-6 text-center transition-colors ${
              dragging ? 'border-ring bg-muted/50' : ''
            }`}
            onDragOver={(event) => {
              event.preventDefault();
              setDragging(true);
            }}
            onDragLeave={() => setDragging(false)}
            onDrop={handleDrop}
            aria-label="Área de envio da imagem do extrato"
          >
            <input
              ref={fileInputRef}
              id="import-file"
              type="file"
              accept="image/png,image/jpeg,image/webp"
              className="sr-only"
              disabled={uploading}
              onChange={(event) => {
                const selected = event.target.files?.[0];
                if (selected !== undefined && acceptFile(selected)) {
                  void submit(selected);
                }
                event.target.value = '';
              }}
            />
            {uploading ? (
              <div className="flex w-full flex-col items-center gap-2" role="status" aria-live="polite" aria-busy="true">
                <Skeleton className="h-5 w-3/4" />
                <p className="text-sm text-muted-foreground">
                  Lendo o extrato… ({elapsedSeconds}s). A leitura pode levar ~10s.
                </p>
              </div>
            ) : (
              <>
                <div className="flex flex-wrap items-center justify-center gap-2">
                  <Button
                    type="button"
                    onClick={() => fileInputRef.current?.click()}
                    aria-describedby="import-file-hint"
                  >
                    {file === null ? 'Escolher imagem' : `Trocar (${file.name})`}
                  </Button>
                  <Button type="button" variant="outline" onClick={() => void handleSample()}>
                    Usar extrato de exemplo
                  </Button>
                </div>
                <p id="import-file-hint" className="text-xs text-muted-foreground">
                  ou arraste e solte aqui — PNG, JPEG ou WebP, até 5 MB
                </p>
              </>
            )}
          </div>

          {fileError !== null && (
            <p id="import-file-error" role="alert" className="text-sm text-destructive">
              {fileError}
            </p>
          )}

          <div className="flex flex-wrap items-end gap-3">
            <div className="flex w-40 flex-col gap-1">
              <Label htmlFor="import-saldo-inicial" className="text-xs">
                Saldo inicial (opcional)
              </Label>
              <Input
                id="import-saldo-inicial"
                value={saldoInicialText}
                inputMode="decimal"
                autoComplete="off"
                placeholder="0,00"
                className="text-right font-mono tabular-nums"
                disabled={uploading}
                onChange={(event) => setSaldoInicialText(event.target.value)}
              />
            </div>
            <div className="flex w-40 flex-col gap-1">
              <Label htmlFor="import-saldo-final" className="text-xs">
                Saldo final (opcional)
              </Label>
              <Input
                id="import-saldo-final"
                value={saldoFinalText}
                inputMode="decimal"
                autoComplete="off"
                placeholder="0,00"
                className="text-right font-mono tabular-nums"
                disabled={uploading}
                onChange={(event) => setSaldoFinalText(event.target.value)}
              />
            </div>
            <span className="text-xs text-muted-foreground">
              Usados na conferência quando o print não mostra o saldo de todas as linhas.
            </span>
          </div>

          {feedback !== null && (
            <Alert variant="destructive" aria-live="polite">
              <div className="flex flex-wrap items-center gap-2">
                <Badge variant="destructive">{importBadgeLabel(feedback)}</Badge>
                <AlertTitle>{feedback.title}</AlertTitle>
              </div>
              <AlertDescription>
                <p>{feedback.message}</p>
              </AlertDescription>
            </Alert>
          )}

          {hasLines && (
            <>
              <section aria-label="Resumo da revisão" className="flex flex-col gap-2">
                <div className="grid grid-cols-1 gap-2 rounded-lg border bg-muted/30 p-2.5 text-sm sm:grid-cols-3">
                  <div className="flex flex-col">
                    <span className="text-xs text-muted-foreground">Total de entradas</span>
                    <span className="font-mono tabular-nums">{formatCents(totals.incomeCents)}</span>
                  </div>
                  <div className="flex flex-col">
                    <span className="text-xs text-muted-foreground">Total de saídas</span>
                    <span className="font-mono tabular-nums">{formatCents(totals.expenseCents)}</span>
                  </div>
                  <div className="flex flex-col">
                    <span className="text-xs text-muted-foreground">Conferência (entradas − saídas)</span>
                    <span className="flex items-center gap-2">
                      <span className="font-mono tabular-nums">
                        {formatSignedCents(totals.differenceCents)}
                      </span>
                      {conference.kind === 'ok' && <Badge variant="secondary">fecha</Badge>}
                      {conference.kind === 'mismatch' && (
                        <Badge variant="destructive">
                          não fecha ({conference.indexes.length} linha
                          {conference.indexes.length === 1 ? '' : 's'})
                        </Badge>
                      )}
                    </span>
                    {conference.kind === 'noData' && (
                      <span className="text-xs text-muted-foreground">
                        Sem saldo por linha e sem saldo final informado: nada a conferir.
                      </span>
                    )}
                  </div>
                </div>
              </section>

              <section aria-label="Linhas do extrato" className="flex flex-col gap-2">
                <div className="flex items-center justify-between gap-2">
                  <h3 className="text-sm font-medium">Revisão das linhas</h3>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    onClick={() => setLines((current) => [...current, createLine('EXPENSE')])}
                  >
                    + Adicionar linha
                  </Button>
                </div>

                <Table>
                  <TableHeader>
                    <TableRow>
                      <TableHead className="w-32">Data</TableHead>
                      <TableHead>Descrição</TableHead>
                      <TableHead className="w-32 text-right">Valor (R$)</TableHead>
                      <TableHead className="w-28">Tipo</TableHead>
                      <TableHead className="w-12">
                        <span className="sr-only">Remover</span>
                      </TableHead>
                    </TableRow>
                  </TableHeader>
                  <TableBody>
                    {lines.map((line, index) => (
                      <TableRowGroup key={line.key} line={line}>
                        <TableCell>
                          <Input
                            aria-label={`Data da linha ${index + 1}`}
                            value={line.date}
                            autoComplete="off"
                            placeholder="2026-02-01"
                            className="font-mono text-xs"
                            onChange={(event) => updateLine(line.key, { date: event.target.value })}
                          />
                        </TableCell>
                        <TableCell>
                          <Input
                            aria-label={`Descrição da linha ${index + 1}`}
                            value={line.description}
                            autoComplete="off"
                            onChange={(event) =>
                              updateLine(line.key, { description: event.target.value })
                            }
                          />
                          {line.warning !== null && (
                            <p role="status" className="mt-1 text-xs text-amber-700 dark:text-amber-400">
                              ⚠ {line.warning}
                            </p>
                          )}
                        </TableCell>
                        <TableCell>
                          <Input
                            aria-label={`Valor da linha ${index + 1}`}
                            value={line.amountText}
                            inputMode="decimal"
                            autoComplete="off"
                            placeholder="0,00"
                            className="text-right font-mono tabular-nums"
                            onChange={(event) =>
                              updateLine(line.key, {
                                amountText: event.target.value,
                                amountCents: parseCentsOrNull(event.target.value),
                              })
                            }
                          />
                        </TableCell>
                        <TableCell>
                          <Select
                            items={TYPE_ITEMS}
                            value={line.type}
                            onValueChange={(value) => {
                              if (value === 'INCOME' || value === 'EXPENSE') {
                                updateLine(line.key, { type: value });
                              }
                            }}
                          >
                            <SelectTrigger
                              className="w-full"
                              aria-label={`Tipo da linha ${index + 1}`}
                            >
                              <SelectValue />
                            </SelectTrigger>
                            <SelectContent>
                              {TYPE_ITEMS.map((item) => (
                                <SelectItem key={item.value} value={item.value}>
                                  {item.label}
                                </SelectItem>
                              ))}
                            </SelectContent>
                          </Select>
                        </TableCell>
                        <TableCell>
                          <Button
                            type="button"
                            variant="ghost"
                            size="icon"
                            aria-label={`Remover linha ${index + 1}`}
                            onClick={() =>
                              setLines((current) => current.filter((entry) => entry.key !== line.key))
                            }
                          >
                            ✕
                          </Button>
                        </TableCell>
                      </TableRowGroup>
                    ))}
                  </TableBody>
                </Table>
              </section>

              <section aria-label="Exportar CSV" className="flex flex-wrap items-center gap-3">
                <Button type="button" variant="outline" onClick={downloadCsv}>
                  Baixar CSV
                </Button>
                <div className="flex items-center gap-2">
                  <input
                    id="import-csv-header"
                    type="checkbox"
                    checked={includeHeader}
                    onChange={(event) => setIncludeHeader(event.target.checked)}
                    className="size-4 accent-[var(--primary)]"
                  />
                  <Label htmlFor="import-csv-header" className="text-sm">
                    Incluir cabeçalho (data;descricao;valor;tipo)
                  </Label>
                </div>
                <span className="text-xs text-muted-foreground">
                  Valor com vírgula decimal; arquivo UTF-8 com BOM.
                </span>
              </section>
            </>
          )}

          {!hasLines && !uploading && feedback === null && (
            <p className="text-sm text-muted-foreground">
              As linhas lidas aparecem aqui para revisão antes de exportar.
            </p>
          )}
        </div>
      </CardContent>
    </Card>
  );
}

/** Linha da tabela com destaque de fundo quando o backend citou a linha num aviso. */
function TableRowGroup({
  line,
  children,
}: {
  line: FormLine;
  children: React.ReactNode;
}) {
  return (
    <TableRow className={line.warning !== null ? 'bg-amber-500/10' : undefined}>
      {children}
    </TableRow>
  );
}
