-- =====================================================================
--  012 - Eliminar el cliente PVC-02 (Yimen) creado por error en la red
--        Porvenir, para poder migrar al original (C-15, de Shiaunto).
--
--  Qué hace:
--   1. Comprueba que exista UNA red "Porvenir" y UN solo cliente vigente
--      con código PVC-02 que se llame Yimen en esa red.
--   2. Comprueba que NO tenga pagos. Si tiene pagos, se detiene y no
--      borra nada.
--   3. Borra sus registros generados automáticamente (cargos, colas,
--      consumo del mes, usuario si lo tuviera) y por último el cliente.
--      Todo dentro de una transacción: si algo falla, no queda a medias.
--
--  NO toca al cliente C-15 (Yimen) de Shiaunto.
--  Ejecutar COMPLETO en MySQL Workbench con avnadmin (Aiven) o root
--  (local). Si el script se detiene con un mensaje, no cambió nada.
-- =====================================================================

USE wisp_db;

-- Workbench en modo "Safe Updates" bloquea DELETE sin clave primaria.
-- Se desactiva solo para esta sesión.
SET SQL_SAFE_UPDATES = 0;

-- ---------------------------------------------------------------------
-- 0. REVISIÓN (solo lectura)
-- ---------------------------------------------------------------------
SELECT id, nombre FROM redes;

SELECT id, codigo, nombres, red_id, estado FROM clientes WHERE codigo_vigente = 'PVC-02';

SELECT id, codigo, nombres, red_id, estado FROM clientes WHERE codigo IN ('PVC-02', 'C-15');

-- ---------------------------------------------------------------------
-- 1. PROCEDIMIENTO que hace el borrado con todas las comprobaciones
-- ---------------------------------------------------------------------
DROP PROCEDURE IF EXISTS eliminar_pvc02_012;
DELIMITER $$
CREATE PROCEDURE eliminar_pvc02_012()
BEGIN
  DECLARE v_redes    INT DEFAULT 0;
  DECLARE v_clientes INT DEFAULT 0;
  DECLARE v_yimen    INT DEFAULT 0;
  DECLARE v_pagos    INT DEFAULT 0;
  DECLARE v_red_id   INT;
  DECLARE v_cli_id   INT;

  -- Si algo falla a mitad del borrado, deshace todo
  DECLARE EXIT HANDLER FOR SQLEXCEPTION
  BEGIN
    ROLLBACK;
    RESIGNAL;
  END;

  -- Comprobaciones (no cambian nada)
  SELECT COUNT(*) INTO v_redes FROM redes WHERE nombre = 'Porvenir';
  IF v_redes <> 1 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT =
      'Debe existir exactamente una red llamada Porvenir. No se cambio nada.';
  END IF;

  SELECT id INTO v_red_id FROM redes WHERE nombre = 'Porvenir';

  SELECT COUNT(*) INTO v_clientes FROM clientes
   WHERE codigo_vigente = 'PVC-02' AND red_id = v_red_id;
  IF v_clientes <> 1 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT =
      'Debe existir exactamente un cliente vigente PVC-02 en Porvenir. No se cambio nada.';
  END IF;

  SELECT id INTO v_cli_id FROM clientes
   WHERE codigo_vigente = 'PVC-02' AND red_id = v_red_id;

  SELECT COUNT(*) INTO v_yimen FROM clientes
   WHERE id = v_cli_id AND nombres LIKE '%Yimen%';
  IF v_yimen <> 1 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT =
      'El cliente PVC-02 no se llama Yimen. No se cambio nada. Revisa el nombre en el script.';
  END IF;

  SELECT COUNT(*) INTO v_pagos FROM pagos WHERE cliente_id = v_cli_id;
  IF v_pagos > 0 THEN
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT =
      'El cliente PVC-02 TIENE pagos registrados. No se elimino nada. Revisa SELECT * FROM pagos WHERE cliente_id con su id.';
  END IF;

  -- Borrado (todo o nada)
  START TRANSACTION;

  DELETE FROM tokens_recuperacion
   WHERE usuario_id IN (SELECT id FROM usuarios WHERE cliente_id = v_cli_id);

  DELETE FROM usuarios WHERE cliente_id = v_cli_id;

  DELETE FROM cargo_ajustes
   WHERE cargo_id IN (SELECT id FROM cargos WHERE cliente_id = v_cli_id);

  DELETE FROM cargos WHERE cliente_id = v_cli_id;

  DELETE FROM consumo_mensual WHERE cliente_id = v_cli_id;

  DELETE FROM acciones_cola
   WHERE cola_id IN (SELECT id FROM colas WHERE cliente_id = v_cli_id);

  DELETE FROM colas WHERE cliente_id = v_cli_id;

  DELETE FROM clientes WHERE id = v_cli_id;

  COMMIT;
END$$
DELIMITER ;

-- ---------------------------------------------------------------------
-- 2. EJECUTAR EL BORRADO
-- ---------------------------------------------------------------------
CALL eliminar_pvc02_012();

DROP PROCEDURE IF EXISTS eliminar_pvc02_012;

-- ---------------------------------------------------------------------
-- 3. VERIFICACIÓN: debe salir C-15 (Shiaunto) y NO debe salir PVC-02
-- ---------------------------------------------------------------------
SELECT id, codigo, nombres, red_id, estado FROM clientes WHERE codigo IN ('PVC-02', 'C-15');
