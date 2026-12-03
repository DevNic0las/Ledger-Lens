-- Plano de contas pessoal para desenvolvimento e demos.
--
-- NÃO é migration. Vive em docs/dev/ de propósito: o Flyway aplica tudo que está em
-- src/main/resources/db/migration, e um seed lá dentro rodaria em produção e nos testes.
--
-- Aplicar com:
--   docker compose exec -T db psql -U postgres -d ll -v ON_ERROR_STOP=1 < docs/dev/seed-accounts.sql
-- ou contra qualquer banco já migrado:
--   psql "postgresql://postgres:pw@localhost:5432/ll" -v ON_ERROR_STOP=1 -f docs/dev/seed-accounts.sql
--
-- Idempotente: ON CONFLICT na constraint account_name_currency_key (migration V2) faz o
-- segundo run não falhar nem duplicar. Os ids são fixos, e não gen_random_uuid(), para que
-- o mesmo plano de contas seja idêntico entre máquinas e entre execuções: assim um teste
-- manual ou uma anotação de sugestão aponta para o mesmo uuid em qualquer lugar.
--
-- Moeda em maiúsculas de 3 letras: o construtor de Account recusa qualquer outro formato,
-- e a coluna é CHAR(3).

BEGIN;

INSERT INTO account (id, name, type, currency) VALUES
    -- Contas de patrimônio e liquidez
    ('a0000000-0000-4000-8000-000000000001', 'Conta Corrente',            'ASSET',     'BRL'),
    ('a0000000-0000-4000-8000-000000000002', 'Nubank',                    'ASSET',     'BRL'),
    ('a0000000-0000-4000-8000-000000000003', 'Cartão de Crédito',         'LIABILITY', 'BRL'),

    -- Despesas do dia a dia
    ('a0000000-0000-4000-8000-000000000004', 'Alimentação',               'EXPENSE',   'BRL'),
    ('a0000000-0000-4000-8000-000000000005', 'Mercado',                   'EXPENSE',   'BRL'),
    ('a0000000-0000-4000-8000-000000000006', 'Transporte',                'EXPENSE',   'BRL'),
    ('a0000000-0000-4000-8000-000000000007', 'Moradia',                   'EXPENSE',   'BRL'),
    ('a0000000-0000-4000-8000-000000000008', 'Lazer',                     'EXPENSE',   'BRL'),
    ('a0000000-0000-4000-8000-000000000009', 'Saúde',                     'EXPENSE',   'BRL'),
    ('a0000000-0000-4000-8000-00000000000a', 'Educação',                  'EXPENSE',   'BRL'),
    ('a0000000-0000-4000-8000-00000000000b', 'Assinaturas',               'EXPENSE',   'BRL'),

    -- Receitas
    ('a0000000-0000-4000-8000-00000000000c', 'Salário',                   'REVENUE',   'BRL'),
    ('a0000000-0000-4000-8000-00000000000d', 'Freelance',                 'REVENUE',   'BRL'),
    ('a0000000-0000-4000-8000-00000000000e', 'Rendimentos',               'REVENUE',   'BRL'),

    -- Patrimônio líquido
    ('a0000000-0000-4000-8000-00000000000f', 'Patrimônio',                'EQUITY',    'BRL')
ON CONFLICT ON CONSTRAINT account_name_currency_key DO NOTHING;

COMMIT;

-- Conferência rápida depois de aplicar:
--   SELECT type, count(*) FROM account GROUP BY type ORDER BY type;
