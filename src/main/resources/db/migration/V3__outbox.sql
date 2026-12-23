ALTER TABLE catalog_tentativas_reserva ADD COLUMN saga_id UUID;

CREATE TABLE catalog_outbox (
    evento_id UUID PRIMARY KEY,
    operacao_id UUID NOT NULL,
    tipo VARCHAR(40) NOT NULL,
    saga_id UUID NOT NULL,
    correlation_id VARCHAR(128) NOT NULL,
    causation_id UUID,
    os_id BIGINT NOT NULL,
    reserva_id UUID,
    itens JSONB NOT NULL,
    criado_em TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    publicado_em TIMESTAMPTZ,
    UNIQUE (operacao_id, tipo)
);
CREATE INDEX catalog_outbox_pendente_idx ON catalog_outbox (criado_em, evento_id) WHERE publicado_em IS NULL;
