CREATE SEQUENCE catalog_servico_id_seq AS BIGINT START WITH 1;
SELECT setval('catalog_servico_id_seq', GREATEST(COALESCE((SELECT MAX(referencia_id) FROM catalog_itens WHERE tipo='SERVICO'),0),1), COALESCE((SELECT MAX(referencia_id) FROM catalog_itens WHERE tipo='SERVICO'),0)>0);
