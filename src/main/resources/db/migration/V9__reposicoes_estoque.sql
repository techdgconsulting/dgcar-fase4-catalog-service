CREATE TABLE catalog_reposicoes (
    operacao_id UUID PRIMARY KEY,
    peca_id BIGINT NOT NULL CHECK (peca_id > 0),
    quantidade INTEGER NOT NULL CHECK (quantidade > 0),
    estoque_resultante INTEGER CHECK (estoque_resultante >= 0),
    registrado_em TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
