CREATE TABLE catalog_consultas_precos (
    operacao_id UUID PRIMARY KEY,
    comando JSONB NOT NULL,
    evento_id UUID NOT NULL UNIQUE,
    resposta JSONB NOT NULL,
    criado_em TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    publicado_em TIMESTAMPTZ
);
CREATE INDEX catalog_consultas_precos_pendentes ON catalog_consultas_precos (criado_em, evento_id) WHERE publicado_em IS NULL;
