CREATE TABLE catalog_estoque_minimo (
    peca_id BIGINT PRIMARY KEY CHECK (peca_id > 0),
    estoque_minimo INTEGER NOT NULL CHECK (estoque_minimo >= 0)
);
