-- =====================================================================
--  017 - Caja combinada
--  Una red marcada con caja_combinada = 1 aparece en la opción combinada
--  de la pantalla Caja (ej: "Shiaunto + Porvenir"): se ven juntas, con el
--  Starlink de cada una. Se cambia después en Redes > Editar.
--
--  Ejecutar COMPLETO en MySQL Workbench con avnadmin (Aiven) o root (local),
--  después de 016. Se puede volver a ejecutar sin error (IF NOT EXISTS).
--  OJO: la app no arranca (ddl-auto=validate) si no se ejecuta antes de
--  desplegar el código que usa esta columna.
-- =====================================================================

USE wisp_db;

-- 1. La columna (0 = no va en la caja combinada)
SET @existe = (SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'redes' AND COLUMN_NAME = 'caja_combinada');
SET @sql = IF(@existe = 0,
              'ALTER TABLE redes ADD COLUMN caja_combinada TINYINT(1) NOT NULL DEFAULT 0',
              'SELECT 1');
PREPARE sentencia FROM @sql;
EXECUTE sentencia;
DEALLOCATE PREPARE sentencia;

-- 2. Shiaunto y Porvenir quedan juntas (Cuypirmarca sigue separada). Revisa el nombre exacto con:
--    SELECT id, nombre, caja_combinada FROM redes;
UPDATE redes
   SET caja_combinada = 1
 WHERE REPLACE(LOWER(nombre), ' ', '') LIKE '%shiaunto%'
    OR REPLACE(LOWER(nombre), ' ', '') LIKE '%porvenir%';

-- ---------------------------------------------------------------------
-- VERIFICACIÓN: las redes con caja_combinada = 1 son las que deben salir juntas
-- ---------------------------------------------------------------------
SELECT id, nombre, caja_combinada FROM redes ORDER BY nombre;
