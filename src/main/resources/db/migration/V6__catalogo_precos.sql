CREATE TABLE catalog_itens (
    tipo VARCHAR(10) NOT NULL CHECK (tipo IN ('PECA', 'SERVICO')),
    referencia_id BIGINT NOT NULL CHECK (referencia_id > 0),
    versao BIGINT NOT NULL CHECK (versao > 0),
    PRIMARY KEY (tipo, referencia_id)
);

CREATE TABLE catalog_item_versoes (
    tipo VARCHAR(10) NOT NULL,
    referencia_id BIGINT NOT NULL,
    versao BIGINT NOT NULL CHECK (versao > 0),
    descricao VARCHAR(500) NOT NULL CHECK (length(trim(descricao)) > 0),
    preco_unitario NUMERIC(15,2) NOT NULL CHECK (preco_unitario >= 0),
    ativo BOOLEAN NOT NULL,
    registrado_em TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tipo, referencia_id, versao),
    FOREIGN KEY (tipo, referencia_id) REFERENCES catalog_itens(tipo, referencia_id)
);
