-- =====================================================================
--  016 - Registro de renovaciones del Starlink
--  Cada vez que se paga el Starlink de una red se registra aquí (fecha y
--  monto) y se guarda como gasto en la caja de esa red. Esa renovación
--  REEMPLAZA al descuento automático de ese mes: una red tiene como mucho
--  una renovación por mes (UNIQUE red_id + periodo).
--
--  periodo = primer día del mes que cubre el pago (ej: 2026-12-01).
--  fecha   = día en que se pagó.
--
--  Ejecutar COMPLETO en MySQL Workbench con avnadmin (Aiven) o root (local),
--  después de 015. Se puede volver a ejecutar sin error (IF NOT EXISTS).
-- =====================================================================

USE wisp_db;

CREATE TABLE IF NOT EXISTS starlink_renovaciones (
  id              INT AUTO_INCREMENT PRIMARY KEY,
  red_id          INT          NOT NULL,
  periodo         DATE         NOT NULL,                 -- primer día del mes que cubre
  fecha           DATE         NOT NULL,                 -- día en que se pagó
  monto           DECIMAL(8,2) NOT NULL,
  registrado_por  INT          NOT NULL,                 -- qué admin lo registró
  creado_en       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_renovacion_red     FOREIGN KEY (red_id)         REFERENCES redes(id),
  CONSTRAINT fk_renovacion_usuario FOREIGN KEY (registrado_por) REFERENCES usuarios(id),
  CONSTRAINT uk_renovacion_mes     UNIQUE (red_id, periodo),
  CONSTRAINT chk_renovacion_monto  CHECK (monto > 0),
  CONSTRAINT chk_renovacion_periodo CHECK (DAY(periodo) = 1)
);

-- ---------------------------------------------------------------------
-- VERIFICACIÓN: debe aparecer la tabla vacía, con sus columnas
-- ---------------------------------------------------------------------
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'starlink_renovaciones'
 ORDER BY ORDINAL_POSITION;
