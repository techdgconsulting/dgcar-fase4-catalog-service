CREATE TABLE catalog_pecas (
    id BIGINT PRIMARY KEY CHECK (id > 0),
    quantidade_estoque INTEGER NOT NULL CHECK (quantidade_estoque >= 0),
    quantidade_reservada INTEGER NOT NULL DEFAULT 0 CHECK (quantidade_reservada >= 0 AND quantidade_reservada <= quantidade_estoque)
);

CREATE TABLE catalog_tentativas_reserva (
    operacao_id UUID PRIMARY KEY,
    os_id BIGINT NOT NULL CHECK (os_id > 0),
    fingerprint CHAR(64) NOT NULL,
    resultado VARCHAR(20) NOT NULL CHECK (resultado IN ('PENDENTE', 'RESERVADA', 'INSUFICIENTE')),
    reserva_id UUID UNIQUE,
    CHECK ((resultado = 'RESERVADA') = (reserva_id IS NOT NULL))
);

CREATE TABLE catalog_tentativa_itens (
    operacao_id UUID NOT NULL REFERENCES catalog_tentativas_reserva(operacao_id),
    peca_id BIGINT NOT NULL CHECK (peca_id > 0),
    quantidade INTEGER NOT NULL CHECK (quantidade > 0),
    indisponivel BOOLEAN NOT NULL,
    PRIMARY KEY (operacao_id, peca_id)
);
