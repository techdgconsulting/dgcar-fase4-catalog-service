-- Reposições anteriores não são publicadas retroativamente sem reconciliação.
ALTER TABLE catalog_reposicoes ADD COLUMN evento_id UUID UNIQUE;
ALTER TABLE catalog_reposicoes ADD COLUMN publicado_em TIMESTAMPTZ;
CREATE INDEX catalog_reposicoes_pendentes ON catalog_reposicoes(registrado_em,operacao_id)
    WHERE evento_id IS NOT NULL AND publicado_em IS NULL;
