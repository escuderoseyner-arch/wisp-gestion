-- =====================================================================
--  013 - Migrar cliente a otra red (cambio de MikroTik / antena)
--  Guarda de dónde vino el cliente y cuándo se movió:
--    * migrado_desde_red_id : red anterior (redes.id)
--    * migrado_desde_codigo : código que tenía en la red anterior (ej: C-15)
--    * fecha_migracion      : día en que se hizo la migración
--  Los pagos anteriores a fecha_migracion siguen en la Caja de la red
--  anterior (la app lo decide al registrar cada pago).
--
--  Si un cliente nunca fue migrado, las 3 columnas quedan en NULL.
--  Las 3 deben estar llenas o vacías a la vez (CHECK chk_cliente_migrado).
--
--  Ejecutar COMPLETO en MySQL Workbench con avnadmin (Aiven) o root
--  (local), después de 012. Se puede volver a ejecutar sin error.
-- =====================================================================

USE wisp_db;

DROP PROCEDURE IF EXISTS m013_esquema;
DELIMITER $$
CREATE PROCEDURE m013_esquema()
BEGIN
  -- 1. Columnas y clave foránea hacia redes
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'clientes'
                   AND COLUMN_NAME = 'migrado_desde_red_id') THEN
    ALTER TABLE clientes
      ADD COLUMN migrado_desde_red_id INT         NULL,
      ADD COLUMN migrado_desde_codigo VARCHAR(10) NULL,
      ADD COLUMN fecha_migracion      DATE        NULL,
      ADD CONSTRAINT fk_cliente_migrado_red FOREIGN KEY (migrado_desde_red_id) REFERENCES redes(id);
  END IF;

  -- 2. Las tres columnas van juntas: todas vacías (nunca migrado) o todas llenas
  IF NOT EXISTS (SELECT 1 FROM information_schema.TABLE_CONSTRAINTS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'clientes'
                   AND CONSTRAINT_NAME = 'chk_cliente_migrado') THEN
    ALTER TABLE clientes
      ADD CONSTRAINT chk_cliente_migrado CHECK (
        (migrado_desde_red_id IS NULL AND migrado_desde_codigo IS NULL AND fecha_migracion IS NULL) OR
        (migrado_desde_red_id IS NOT NULL AND migrado_desde_codigo IS NOT NULL AND fecha_migracion IS NOT NULL)
      );
  END IF;
END$$
DELIMITER ;

CALL m013_esquema();

DROP PROCEDURE IF EXISTS m013_esquema;

-- ---------------------------------------------------------------------
-- VERIFICACIÓN: deben aparecer las 3 columnas nuevas
-- ---------------------------------------------------------------------
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'clientes'
   AND COLUMN_NAME IN ('migrado_desde_red_id', 'migrado_desde_codigo', 'fecha_migracion');
