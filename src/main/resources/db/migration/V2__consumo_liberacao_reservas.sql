ALTER TABLE catalog_tentativa_itens
    ADD COLUMN quantidade_consumida INTEGER NOT NULL DEFAULT 0 CHECK (quantidade_consumida >= 0),
    ADD COLUMN quantidade_liberada INTEGER NOT NULL DEFAULT 0 CHECK (quantidade_liberada >= 0),
    ADD CONSTRAINT catalog_item_saldo_valido CHECK (quantidade_consumida + quantidade_liberada <= quantidade);

CREATE TABLE catalog_movimentos_reserva (
    operacao_id UUID PRIMARY KEY,
    reserva_id UUID NOT NULL,
    tipo VARCHAR(10) NOT NULL CHECK (tipo IN ('CONSUMO', 'LIBERACAO')),
    solicitacao TEXT NOT NULL,
    concluida BOOLEAN NOT NULL DEFAULT FALSE
);
