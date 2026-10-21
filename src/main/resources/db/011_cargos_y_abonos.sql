-- =====================================================================
--  011 - Cargos fijos + abonos
--  Antes: un pago = un mes. Ahora:
--    * cargos: cada mes, cada cliente tiene un CARGO con el precio de
--      su plan en ese momento (no cambia aunque el plan cambie).
--    * pagos: cada pago es un ABONO (solo monto). Se reparte solo al
--      mes más antiguo pendiente; lo que sobra queda como saldo a favor.
--    * pago_aplicaciones: cuánto de cada abono cubrió cada cargo.
--    * cargo_ajustes: ajustes o descuentos del ADMIN, con motivo.
--
--  La tabla pagos NO se borra ni cambia de datos: cada pago existente
--  pasa a ser un abono. La Caja apunta a pagos.id, así que su saldo
--  no cambia (no se toca caja_movimientos).
--
--  Migración de los pagos existentes:
--    * El cargo de un mes pagado = lo que pagó; si pagó MÁS que el
--      precio actual de su plan, el cargo es el precio del plan y lo
--      que sobra se aplica al mes siguiente pendiente (o al más antiguo
--      pendiente, o queda como saldo a favor).
--    * Los meses sin pago (desde su inicio hasta este mes, o hasta su
--      retiro) tienen el precio actual de su plan.
--
--  Ejecutar COMPLETO en MySQL Workbench con avnadmin (Aiven) o root
--  (local), después de 010. No registres pagos entre este script y el
--  despliegue de la nueva versión de la app.
--  Se puede volver a ejecutar: crea solo lo que falte y, si ya hay
--  cargos, NO repite la migración de datos.
--  Al final muestra las verificaciones: revísalas.
-- =====================================================================

USE wisp_db;

DROP PROCEDURE IF EXISTS m011_ejecutar;
DROP PROCEDURE IF EXISTS m011_esquema;
DROP PROCEDURE IF EXISTS m011_migrar;

DELIMITER $$

CREATE PROCEDURE m011_ejecutar(IN sentencia TEXT)
BEGIN
  SET @m011_sql = sentencia;
  PREPARE s FROM @m011_sql;
  EXECUTE s;
  DEALLOCATE PREPARE s;
END$$

-- ---------------------------------------------------------------------
-- 1. ESQUEMA
-- ---------------------------------------------------------------------
CREATE PROCEDURE m011_esquema()
BEGIN
  -- 1.1 pagos: ya no es "un pago por mes".
  --     Primero un índice por cliente: la FK fk_pago_cliente usaba uk_pago_mes.
  IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'pagos' AND INDEX_NAME = 'idx_pagos_cliente') THEN
    CALL m011_ejecutar('CREATE INDEX idx_pagos_cliente ON pagos (cliente_id, fecha_pago)');
  END IF;
  IF EXISTS (SELECT 1 FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'pagos' AND INDEX_NAME = 'uk_pago_mes') THEN
    CALL m011_ejecutar('ALTER TABLE pagos DROP INDEX uk_pago_mes');
  END IF;
  -- periodo: el mes que pagaba un pago antiguo. Los abonos nuevos lo dejan en NULL.
  IF EXISTS (SELECT 1 FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'pagos' AND COLUMN_NAME = 'periodo'
               AND IS_NULLABLE = 'NO') THEN
    CALL m011_ejecutar('ALTER TABLE pagos MODIFY periodo DATE NULL');
  END IF;
END$$

DELIMITER ;

CALL m011_esquema();

-- 1.2 CARGOS: uno por cliente y mes
CREATE TABLE IF NOT EXISTS cargos (
  id          INT AUTO_INCREMENT PRIMARY KEY,
  cliente_id  INT          NOT NULL,
  periodo     DATE         NOT NULL,                  -- primer día del mes
  monto       DECIMAL(8,2) NOT NULL,                  -- precio del plan al generarse; no cambia
  creado_en   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_cargo_cliente  FOREIGN KEY (cliente_id) REFERENCES clientes(id),
  CONSTRAINT uk_cargo_mes      UNIQUE (cliente_id, periodo),
  CONSTRAINT chk_cargo_monto   CHECK (monto > 0),
  CONSTRAINT chk_cargo_periodo CHECK (DAY(periodo) = 1),
  INDEX idx_cargos_periodo (periodo)
);

-- 1.3 AJUSTES: solo el ADMIN, con motivo. Negativo = descuento, positivo = recargo.
--     Lo que debe un mes = cargos.monto + suma de sus ajustes (nunca menos de 0).
CREATE TABLE IF NOT EXISTS cargo_ajustes (
  id          INT AUTO_INCREMENT PRIMARY KEY,
  cargo_id    INT          NOT NULL,
  monto       DECIMAL(8,2) NOT NULL,
  motivo      VARCHAR(255) NOT NULL,
  usuario_id  INT          NOT NULL,                  -- el admin que lo hizo
  creado_en   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_ajuste_cargo   FOREIGN KEY (cargo_id)   REFERENCES cargos(id),
  CONSTRAINT fk_ajuste_usuario FOREIGN KEY (usuario_id) REFERENCES usuarios(id),
  CONSTRAINT chk_ajuste_monto  CHECK (monto <> 0)
);

-- 1.4 APLICACIONES: cuánto de cada abono cubrió cada cargo.
--     Saldo a favor de un cliente = sus abonos - lo aplicado (no se guarda).
CREATE TABLE IF NOT EXISTS pago_aplicaciones (
  id          INT AUTO_INCREMENT PRIMARY KEY,
  pago_id     INT          NOT NULL,
  cargo_id    INT          NOT NULL,
  monto       DECIMAL(8,2) NOT NULL,
  creado_en   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  CONSTRAINT fk_aplicacion_pago  FOREIGN KEY (pago_id)  REFERENCES pagos(id),
  CONSTRAINT fk_aplicacion_cargo FOREIGN KEY (cargo_id) REFERENCES cargos(id),
  CONSTRAINT uk_aplicacion       UNIQUE (pago_id, cargo_id),
  CONSTRAINT chk_aplicacion_monto CHECK (monto > 0),
  INDEX idx_aplicaciones_cargo (cargo_id)
);

-- ---------------------------------------------------------------------
-- 2. FOTO DE "ANTES" (para comparar al final)
--    Tablas temporales: desaparecen al cerrar la conexión.
--    Con clave primaria: Aiven puede exigirla (sql_require_primary_key).
-- ---------------------------------------------------------------------
DROP TEMPORARY TABLE IF EXISTS m011_antes_pagados;
CREATE TEMPORARY TABLE m011_antes_pagados (
  cliente_id INT  NOT NULL,
  periodo    DATE NOT NULL,
  PRIMARY KEY (cliente_id, periodo)
);
INSERT INTO m011_antes_pagados
SELECT DISTINCT cliente_id, periodo FROM pagos WHERE periodo IS NOT NULL;

DROP TEMPORARY TABLE IF EXISTS m011_antes_caja;
CREATE TEMPORARY TABLE m011_antes_caja (
  caja_id     INT           NOT NULL PRIMARY KEY,
  saldo       DECIMAL(12,2) NOT NULL,
  movimientos INT           NOT NULL
);
INSERT INTO m011_antes_caja
SELECT caja_id,
       SUM(IF(tipo = 'INGRESO_PAGO', monto, -monto)) AS saldo,
       COUNT(*) AS movimientos
FROM caja_movimientos GROUP BY caja_id;

-- Hoy en Perú (UTC-5, sin horario de verano), aunque el servidor esté en UTC
SET @m011_mes_actual = DATE_FORMAT(DATE(CONVERT_TZ(UTC_TIMESTAMP(), '+00:00', '-05:00')), '%Y-%m-01');

-- ---------------------------------------------------------------------
-- 3. MIGRACIÓN DE DATOS (todo o nada; solo si todavía no hay cargos)
-- ---------------------------------------------------------------------
DELIMITER $$

CREATE PROCEDURE m011_migrar(IN mes_actual DATE)
BEGIN
  DECLARE fin INT DEFAULT 0;
  DECLARE v_pago INT;
  DECLARE v_cliente INT;
  DECLARE v_periodo DATE;
  DECLARE v_resto DECIMAL(8,2);
  DECLARE v_cargo INT;
  DECLARE v_aplica DECIMAL(8,2);
  -- Pagos que pagaron más que el precio actual de su plan, en orden
  DECLARE excedentes CURSOR FOR
    SELECT p.id, p.cliente_id, p.periodo,
           p.monto - (SELECT COALESCE(SUM(a.monto), 0) FROM pago_aplicaciones a WHERE a.pago_id = p.id)
    FROM pagos p
    ORDER BY p.cliente_id, p.periodo, p.fecha_pago, p.id;
  DECLARE CONTINUE HANDLER FOR NOT FOUND SET fin = 1;
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    RESIGNAL;
  END;

  IF (SELECT COUNT(*) FROM cargos) > 0 THEN
    SELECT 'Ya hay cargos: la migración de datos ya se hizo antes. No se cambió nada.' AS aviso;
  ELSE
    START TRANSACTION;

    -- 3.1 Un cargo por cada mes pagado: lo que pagó, como máximo el precio actual de su plan
    INSERT INTO cargos (cliente_id, periodo, monto)
    SELECT p.cliente_id, p.periodo, LEAST(p.monto, pl.precio)
    FROM pagos p
    JOIN clientes c ON c.id = p.cliente_id
    JOIN planes pl ON pl.id = c.plan_id
    WHERE p.periodo IS NOT NULL;

    -- Y ese pago lo cubre completo
    INSERT INTO pago_aplicaciones (pago_id, cargo_id, monto)
    SELECT p.id, cg.id, cg.monto
    FROM pagos p
    JOIN cargos cg ON cg.cliente_id = p.cliente_id AND cg.periodo = p.periodo;

    -- 3.2 Los meses sin pago: desde su inicio hasta este mes (o su retiro), precio actual de su plan
    INSERT INTO cargos (cliente_id, periodo, monto)
    WITH RECURSIVE meses AS (
      SELECT c.id AS cliente_id,
             CAST(DATE_FORMAT(c.fecha_inicio, '%Y-%m-01') AS DATE) AS periodo,
             LEAST(CAST(DATE_FORMAT(COALESCE(c.fecha_retiro, mes_actual), '%Y-%m-01') AS DATE), mes_actual) AS ultimo
      FROM clientes c
      UNION ALL
      SELECT cliente_id, periodo + INTERVAL 1 MONTH, ultimo
      FROM meses
      WHERE periodo + INTERVAL 1 MONTH <= ultimo
    )
    SELECT m.cliente_id, m.periodo, pl.precio
    FROM meses m
    JOIN clientes c ON c.id = m.cliente_id
    JOIN planes pl ON pl.id = c.plan_id
    WHERE m.periodo <= m.ultimo
      AND NOT EXISTS (SELECT 1 FROM cargos cg WHERE cg.cliente_id = m.cliente_id AND cg.periodo = m.periodo);

    -- 3.3 Lo que sobró de cada pago: primero al mes siguiente pendiente,
    --     si no hay, al más antiguo pendiente; si no hay, queda como saldo a favor
    OPEN excedentes;
    lazo: LOOP
      FETCH excedentes INTO v_pago, v_cliente, v_periodo, v_resto;
      IF fin = 1 THEN
        LEAVE lazo;
      END IF;
      WHILE v_resto > 0 DO
        SET v_cargo = COALESCE(
          (SELECT cg.id FROM cargos cg
           WHERE cg.cliente_id = v_cliente AND cg.periodo > v_periodo
             AND cg.monto > (SELECT COALESCE(SUM(a.monto), 0) FROM pago_aplicaciones a WHERE a.cargo_id = cg.id)
           ORDER BY cg.periodo LIMIT 1),
          (SELECT cg.id FROM cargos cg
           WHERE cg.cliente_id = v_cliente
             AND cg.monto > (SELECT COALESCE(SUM(a.monto), 0) FROM pago_aplicaciones a WHERE a.cargo_id = cg.id)
           ORDER BY cg.periodo LIMIT 1));
        IF v_cargo IS NULL THEN
          SET v_resto = 0;   -- queda como saldo a favor
        ELSE
          SET v_aplica = LEAST(v_resto,
            (SELECT cg.monto - (SELECT COALESCE(SUM(a.monto), 0) FROM pago_aplicaciones a WHERE a.cargo_id = cg.id)
             FROM cargos cg WHERE cg.id = v_cargo));
          INSERT INTO pago_aplicaciones (pago_id, cargo_id, monto) VALUES (v_pago, v_cargo, v_aplica)
          ON DUPLICATE KEY UPDATE monto = monto + v_aplica;
          SET v_resto = v_resto - v_aplica;
        END IF;
      END WHILE;
    END LOOP;
    CLOSE excedentes;

    COMMIT;
    SELECT 'Migración hecha.' AS aviso;
  END IF;
END$$

DELIMITER ;

CALL m011_migrar(@m011_mes_actual);

DROP PROCEDURE m011_migrar;
DROP PROCEDURE m011_esquema;
DROP PROCEDURE m011_ejecutar;

-- ---------------------------------------------------------------------
-- 4. VERIFICACIONES
-- ---------------------------------------------------------------------

-- 4.1 DEBE SALIR VACÍO: meses que antes estaban pagados y ahora no
SELECT 'ERROR: mes que estaba pagado y ahora no' AS problema, c.codigo, c.nombres, ap.periodo,
       cg.monto AS cargo, COALESCE(SUM(a.monto), 0) AS abonado
FROM m011_antes_pagados ap
JOIN clientes c ON c.id = ap.cliente_id
LEFT JOIN cargos cg ON cg.cliente_id = ap.cliente_id AND cg.periodo = ap.periodo
LEFT JOIN pago_aplicaciones a ON a.cargo_id = cg.id
GROUP BY c.codigo, c.nombres, ap.periodo, cg.id, cg.monto
HAVING cg.id IS NULL OR COALESCE(SUM(a.monto), 0) < cg.monto;

-- 4.2 DEBE SALIR VACÍO: la Caja cambió de saldo o de movimientos
SELECT 'ERROR: la caja cambió' AS problema, ant.caja_id, ant.saldo AS saldo_antes, ahora.saldo AS saldo_ahora,
       ant.movimientos AS movimientos_antes, ahora.movimientos AS movimientos_ahora
FROM m011_antes_caja ant
LEFT JOIN (SELECT caja_id, SUM(IF(tipo = 'INGRESO_PAGO', monto, -monto)) AS saldo, COUNT(*) AS movimientos
           FROM caja_movimientos GROUP BY caja_id) ahora ON ahora.caja_id = ant.caja_id
WHERE ahora.saldo IS NULL OR ahora.saldo <> ant.saldo OR ahora.movimientos <> ant.movimientos;

-- 4.3 DEBE SALIR VACÍO: un pago aplicado por más de su monto
SELECT 'ERROR: pago aplicado de más' AS problema, p.id, p.monto, SUM(a.monto) AS aplicado
FROM pagos p JOIN pago_aplicaciones a ON a.pago_id = p.id
GROUP BY p.id, p.monto
HAVING SUM(a.monto) > p.monto;

-- 4.4 Para revisar: pagos MAYORES al precio actual de su plan (el excedente se repartió)
SELECT c.codigo, c.nombres, p.periodo AS mes_que_pagaba, p.monto AS pago, pl.precio AS precio_plan,
       p.monto - pl.precio AS excedente
FROM pagos p
JOIN clientes c ON c.id = p.cliente_id
JOIN planes pl ON pl.id = c.plan_id
WHERE p.periodo IS NOT NULL AND p.monto > pl.precio
ORDER BY c.codigo, p.periodo;

-- 4.5 Para revisar: meses que antes NO estaban pagados y ahora tienen abonos (por esos excedentes)
SELECT c.codigo, c.nombres, cg.periodo, cg.monto AS cargo, SUM(a.monto) AS abonado,
       IF(SUM(a.monto) >= cg.monto, 'PAGADO', 'PARCIAL') AS queda
FROM cargos cg
JOIN clientes c ON c.id = cg.cliente_id
JOIN pago_aplicaciones a ON a.cargo_id = cg.id
WHERE NOT EXISTS (SELECT 1 FROM m011_antes_pagados ap WHERE ap.cliente_id = cg.cliente_id AND ap.periodo = cg.periodo)
GROUP BY c.codigo, c.nombres, cg.id, cg.periodo, cg.monto
ORDER BY c.codigo, cg.periodo;

-- 4.6 Resumen por cliente: meses pagados antes y ahora, lo que debe y el saldo a favor
SELECT c.codigo, c.nombres, c.estado,
       (SELECT COUNT(*) FROM m011_antes_pagados ap WHERE ap.cliente_id = c.id) AS meses_pagados_antes,
       (SELECT COUNT(*) FROM cargos cg WHERE cg.cliente_id = c.id
          AND (SELECT COALESCE(SUM(a.monto), 0) FROM pago_aplicaciones a WHERE a.cargo_id = cg.id) >= cg.monto)
         AS meses_pagados_ahora,
       (SELECT COALESCE(SUM(cg.monto - (SELECT COALESCE(SUM(a.monto), 0) FROM pago_aplicaciones a WHERE a.cargo_id = cg.id)), 0)
          FROM cargos cg WHERE cg.cliente_id = c.id) AS debe,
       (SELECT COALESCE(SUM(p.monto), 0) FROM pagos p WHERE p.cliente_id = c.id)
         - (SELECT COALESCE(SUM(a.monto), 0) FROM pago_aplicaciones a JOIN pagos p ON p.id = a.pago_id
            WHERE p.cliente_id = c.id) AS saldo_a_favor
FROM clientes c
ORDER BY c.codigo, c.id;

-- 4.7 Totales: abonos = aplicado + saldo a favor; la caja igual que antes
SELECT (SELECT COUNT(*) FROM pagos) AS abonos, (SELECT SUM(monto) FROM pagos) AS total_abonos,
       (SELECT SUM(monto) FROM pago_aplicaciones) AS total_aplicado,
       (SELECT COUNT(*) FROM cargos) AS cargos, (SELECT SUM(monto) FROM cargos) AS total_cargos;
SELECT ant.caja_id, ant.saldo AS saldo_caja_antes,
       (SELECT SUM(IF(tipo = 'INGRESO_PAGO', monto, -monto)) FROM caja_movimientos m WHERE m.caja_id = ant.caja_id)
         AS saldo_caja_ahora
FROM m011_antes_caja ant;

DROP TEMPORARY TABLE m011_antes_pagados;
DROP TEMPORARY TABLE m011_antes_caja;
