CREATE TABLE catalog_detalhes_servicos (
    servico_id BIGINT PRIMARY KEY CHECK (servico_id > 0),
    descricao VARCHAR(500),
    tempo_estimado_minutos INTEGER CHECK (tempo_estimado_minutos BETWEEN 1 AND 14400)
);
