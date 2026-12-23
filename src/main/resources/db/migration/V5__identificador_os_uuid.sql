-- Não inventa equivalências entre identificadores antigos e novos.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM catalog_tentativas_reserva) OR EXISTS (SELECT 1 FROM catalog_outbox) THEN
    RAISE EXCEPTION 'Migração de os_id exige mapeamento e reconciliação dos dados existentes';
  END IF;
END $$;
ALTER TABLE catalog_tentativas_reserva DROP CONSTRAINT catalog_tentativas_reserva_os_id_check;
ALTER TABLE catalog_tentativas_reserva ALTER COLUMN os_id TYPE UUID USING NULL::UUID;
ALTER TABLE catalog_outbox ALTER COLUMN os_id TYPE UUID USING NULL::UUID;
