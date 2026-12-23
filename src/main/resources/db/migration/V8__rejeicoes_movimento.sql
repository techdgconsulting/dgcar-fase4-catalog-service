CREATE TABLE catalog_rejeicoes_movimento (
    mensagem_id UUID NOT NULL,
    conteudo_sha256 CHAR(64) NOT NULL,
    reserva_id UUID NOT NULL,
    operacao_id UUID NOT NULL,
    saga_id UUID NOT NULL,
    os_id UUID NOT NULL,
    codigo VARCHAR(40) NOT NULL,
    motivo VARCHAR(500) NOT NULL,
    comando JSONB NOT NULL,
    registrado_em TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (mensagem_id, conteudo_sha256)
);
CREATE INDEX catalog_rejeicoes_movimento_reserva_idx ON catalog_rejeicoes_movimento (reserva_id, registrado_em);
