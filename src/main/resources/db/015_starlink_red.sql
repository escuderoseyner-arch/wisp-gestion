-- =====================================================================
--  015 - Pago mensual de Starlink por red
--   * redes.starlink_monto: cuánto cuesta el Starlink de la red al mes (0 = la red no tiene Starlink).
--   * redes.starlink_dia_pago: día del mes (1 a 28) en que se paga.
--   * redes.starlink_proximo_pago: fecha del próximo pago del Starlink.
--  Al guardar una red con starlink_monto > 0, la app crea su caja (si no existe)
--  y sincroniza el descuento mensual de la caja con estos datos.
--
--  Migración de datos: si la caja de una red ya tiene un descuento de Starlink
--  activo (006 / pantalla Caja), se copian monto y día a la red, y el próximo
--  pago se calcula a partir del último descuento aplicado.
--
--  Ejecutar COMPLETO en MySQL Workbench con avnadmin (Aiven) o root (local),
--  después de 014. Se puede volver a ejecutar sin error.
-- =====================================================================

USE wisp_db;

DROP PROCEDURE IF EXISTS m015_esquema;
DELIMITER $$
CREATE PROCEDURE m015_esquema()
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'redes'
                   AND COLUMN_NAME = 'starlink_monto') THEN
    ALTER TABLE redes
      ADD COLUMN starlink_monto         DECIMAL(8,2) NOT NULL DEFAULT 0,
      ADD COLUMN starlink_dia_pago      TINYINT      NULL,
      ADD COLUMN starlink_proximo_pago  DATE         NULL,
      ADD CONSTRAINT chk_red_starlink_monto CHECK (starlink_monto >= 0),
      ADD CONSTRAINT chk_red_starlink_dia   CHECK (starlink_dia_pago IS NULL
                                                   OR starlink_dia_pago BETWEEN 1 AND 28),
      ADD CONSTRAINT chk_red_starlink       CHECK (starlink_monto = 0
                                                   OR (starlink_dia_pago IS NOT NULL
                                                       AND starlink_proximo_pago IS NOT NULL));

    -- Copiar el descuento que ya tienen las cajas (solo las que descuentan)
    UPDATE redes r
      JOIN cajas c ON c.red_id = r.id
       SET r.starlink_monto = c.descuento_monto,
           r.starlink_dia_pago = c.descuento_dia,
           r.starlink_proximo_pago = DATE(DATE_ADD(
               DATE_FORMAT(COALESCE(
                   (SELECT DATE_ADD(MAX(m.periodo_descuento), INTERVAL 1 MONTH)
                      FROM caja_movimientos m
                     WHERE m.caja_id = c.id),
                   c.descuento_desde), '%Y-%m-01'),
               INTERVAL (c.descuento_dia - 1) DAY))
     WHERE c.descuento_activo = 1 AND c.descuento_monto > 0;
  END IF;
END$$
DELIMITER ;

CALL m015_esquema();

DROP PROCEDURE IF EXISTS m015_esquema;

-- ---------------------------------------------------------------------
-- VERIFICACIÓN: 3 columnas nuevas y, en las redes con caja, sus datos de Starlink
-- ---------------------------------------------------------------------
SELECT COLUMN_NAME, COLUMN_TYPE, IS_NULLABLE
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'redes'
   AND COLUMN_NAME IN ('starlink_monto', 'starlink_dia_pago', 'starlink_proximo_pago');

SELECT id, nombre, starlink_monto, starlink_dia_pago, starlink_proximo_pago FROM redes;
