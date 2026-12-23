CREATE TABLE catalog_detalhes_pecas (
    peca_id BIGINT PRIMARY KEY CHECK (peca_id > 0),
    descricao VARCHAR(500)
);
