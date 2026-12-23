CREATE TABLE catalog_baixas_administrativas (
    operacao_id UUID PRIMARY KEY,
    peca_id BIGINT NOT NULL CHECK (peca_id > 0),
    quantidade INTEGER NOT NULL CHECK (quantidade > 0),
    responsavel_id UUID NOT NULL,
    motivo VARCHAR(500) NOT NULL CHECK (length(trim(motivo)) > 0),
    estoque_resultante INTEGER CHECK (estoque_resultante >= 0),
    registrado_em TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
