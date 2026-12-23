ALTER TABLE catalog_tentativas_reserva ADD COLUMN orcamento_id BIGINT CHECK (orcamento_id > 0);
ALTER TABLE catalog_tentativas_reserva ADD COLUMN orcamento_versao INTEGER CHECK (orcamento_versao > 0);
