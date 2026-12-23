CREATE SEQUENCE catalog_peca_id_seq AS BIGINT START WITH 1;
SELECT setval('catalog_peca_id_seq', GREATEST(
    COALESCE((SELECT MAX(referencia_id) FROM catalog_itens WHERE tipo='PECA'),0),
    COALESCE((SELECT MAX(id) FROM catalog_pecas),0),1),
    GREATEST(COALESCE((SELECT MAX(referencia_id) FROM catalog_itens WHERE tipo='PECA'),0),
    COALESCE((SELECT MAX(id) FROM catalog_pecas),0)) > 0);
