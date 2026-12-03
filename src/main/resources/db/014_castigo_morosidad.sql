-- =====================================================================
--  014 - Reducción automática de velocidad por morosidad
--   * Nivel 1 (1 mes vencido): tras 24 h del aviso, velocidad de castigo 1 (10/5 Mbps).
--   * Nivel 2 (2 meses vencidos): tras 24 h del segundo aviso, velocidad de castigo 2 (5/1 Mbps).
--   * Al pagar y quedar al día, la velocidad vuelve a la del plan.
--
--  configuracion: velocidades de castigo, horas de gracia y mensaje del nivel 2.
--    (el mensaje del nivel 1 es aviso_texto_vencido, que ya existe)
--  clientes: cuándo empezó cada nivel de aviso (NULL = no está en ese nivel).
--
--  Ejecutar COMPLETO en MySQL Workbench con avnadmin (Aiven) o root (local),
--  después de 013. Se puede volver a ejecutar sin error.
-- =====================================================================

USE wisp_db;

DROP PROCEDURE IF EXISTS m014_esquema;
DELIMITER $$
CREATE PROCEDURE m014_esquema()
BEGIN
  -- 1. Configuración de la empresa
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'configuracion'
                   AND COLUMN_NAME = 'castigo_nivel1_bajada_mbps') THEN
    ALTER TABLE configuracion
      ADD COLUMN castigo_nivel1_bajada_mbps INT NOT NULL DEFAULT 10,
      ADD COLUMN castigo_nivel1_subida_mbps INT NOT NULL DEFAULT 5,
      ADD COLUMN castigo_nivel2_bajada_mbps INT NOT NULL DEFAULT 5,
      ADD COLUMN castigo_nivel2_subida_mbps INT NOT NULL DEFAULT 1,
      ADD COLUMN castigo_gracia_horas       INT NOT NULL DEFAULT 24,
      ADD COLUMN aviso_texto_nivel2         VARCHAR(500) NOT NULL DEFAULT 'Hola {nombre}, llevas 2 meses sin pagar internet ({mes}). Debes {monto}. Tu velocidad está reducida. Paga y envíanos tu comprobante por WhatsApp para recuperarla.',
      ADD CONSTRAINT chk_castigo_velocidad CHECK (
        castigo_nivel1_bajada_mbps > 0 AND castigo_nivel1_subida_mbps > 0 AND
        castigo_nivel2_bajada_mbps > 0 AND castigo_nivel2_subida_mbps > 0),
      ADD CONSTRAINT chk_castigo_gracia CHECK (castigo_gracia_horas BETWEEN 1 AND 168);
  END IF;

  -- 2. Cuándo empezó cada nivel de aviso
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'clientes'
                   AND COLUMN_NAME = 'aviso_nivel1_desde') THEN
    ALTER TABLE clientes
      ADD COLUMN aviso_nivel1_desde DATETIME NULL,
      ADD COLUMN aviso_nivel2_desde DATETIME NULL;
  END IF;
END$$
DELIMITER ;

CALL m014_esquema();

DROP PROCEDURE IF EXISTS m014_esquema;

-- ---------------------------------------------------------------------
-- VERIFICACIÓN: deben salir 6 columnas en configuracion y 2 en clientes
-- ---------------------------------------------------------------------
SELECT TABLE_NAME, COLUMN_NAME, COLUMN_TYPE
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE()
   AND ((TABLE_NAME = 'configuracion' AND COLUMN_NAME IN ('castigo_nivel1_bajada_mbps', 'castigo_nivel1_subida_mbps',
                                                          'castigo_nivel2_bajada_mbps', 'castigo_nivel2_subida_mbps',
                                                          'castigo_gracia_horas', 'aviso_texto_nivel2'))
     OR (TABLE_NAME = 'clientes' AND COLUMN_NAME IN ('aviso_nivel1_desde', 'aviso_nivel2_desde')));
