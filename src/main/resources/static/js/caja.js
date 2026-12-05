// Caja por red para ADMIN y OPERADOR: saldo, resumen del mes, retiros, descuento mensual e historial.
// Además, la "caja combinada": las redes marcadas (Redes > Editar) juntas, con el Starlink de cada una
// arriba y una columna que dice de qué red es cada movimiento. Es solo lectura; los retiros se registran por red.
// El saldo lo calcula el servidor sumando movimientos; aquí solo se muestra.

(() => {
  const datos = Sesion.requerir({ rol: document.body.dataset.rol });
  if (!datos) return; // ya se está redirigiendo
  // El OPERADOR ve la caja y registra retiros; no los elimina ni edita Starlink (el servidor lo valida igual)
  const esAdmin = datos.rol === 'ADMIN';

  const URL_CAJAS = '/api/admin/cajas';
  const URL_COMBINADA = URL_CAJAS + '/combinada';
  const VALOR_COMBINADA = 'combinada'; // valor de la opción de la caja combinada en el selector
  const TIPOS = {
    INGRESO_PAGO: 'Pago de cliente',
    DESCUENTO_MENSUAL: 'Starlink',
    RETIRO: 'Retiro',
  };
  const $ = (id) => document.getElementById(id);

  const cajaExito = $('exito');
  const cajaError = $('error');
  const inputMes = $('mes');

  let combinada = false;    // true = se ve la caja combinada (no se puede retirar ni cambiar Starlink desde aquí)
  let cajaId = null;        // caja de una red elegida (null en la combinada)
  let caja = null;          // detalle de la caja elegida (null en la combinada)
  let verTodo = false;      // historial completo en vez de un mes
  let numeroDeCarga = 0;    // descarta respuestas viejas si se cambia rápido de mes

  Sesion.cargarEmpresa();
  $('cerrar-sesion').addEventListener('click', Sesion.cerrar);
  $('red').addEventListener('change', () => elegirCaja($('red').value));
  $('boton-retiro').addEventListener('click', abrirRetiro);
  $('boton-cancelar-retiro').addEventListener('click', cerrarRetiro);
  $('form-retiro').addEventListener('submit', guardarRetiro);
  $('boton-registrar-starlink').addEventListener('click', abrirRenovacion);
  $('boton-cancelar-renovacion').addEventListener('click', cerrarRenovacion);
  $('form-renovacion').addEventListener('submit', guardarRenovacion);
  $('mes-anterior').addEventListener('click', () => moverMes(-1));
  $('mes-siguiente').addEventListener('click', () => moverMes(1));
  inputMes.addEventListener('change', () => { if (inputMes.value) cargarHistorial(); });
  $('boton-ver-todo').addEventListener('click', () => {
    verTodo = !verTodo;
    cargarHistorial();
  });

  inputMes.value = Formato.mesActual();
  iniciar();

  // ---------- Carga ----------

  async function iniciar() {
    try {
      const cajas = await Sesion.api(URL_CAJAS);
      if (cajas.length === 0) {
        $('sin-cajas').hidden = false;
        return;
      }
      const opciones = cajas.map((c) => opcion(c.id, c.redNombre));
      // La caja combinada aparece si hay dos o más redes marcadas que este usuario puede ver
      const combinadaDatos = await Sesion.api(URL_COMBINADA).catch(() => null);
      if (combinadaDatos && combinadaDatos.cajas.length >= 2) {
        opciones.push(opcion(VALOR_COMBINADA, combinadaDatos.nombre));
      }
      $('red').replaceChildren(...opciones);
      $('vista').hidden = false;
      await elegirCaja(String(cajas[0].id));
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    } finally {
      $('cargando').hidden = true;
    }
  }

  function opcion(valor, texto) {
    const o = document.createElement('option');
    o.value = valor;
    o.textContent = texto;
    return o;
  }

  async function elegirCaja(valor) {
    combinada = valor === VALOR_COMBINADA;
    cajaId = combinada ? null : Number(valor);
    Sesion.ocultar(cajaExito);
    Sesion.ocultar(cajaError);
    cerrarRetiro();
    cerrarRenovacion();
    aplicarModo();
    await Promise.all([cargarDetalle(), cargarHistorial()]);
  }

  // Lo que cambia entre una red y la caja combinada
  function aplicarModo() {
    $('panel-starlink-combinada').hidden = !combinada;
    $('linea-starlink').hidden = combinada;
    $('boton-retiro').hidden = combinada;
    $('titulo-saldo').textContent = combinada ? 'Saldo combinado' : 'Saldo de la caja';
    $('th-red').hidden = !combinada;
  }

  async function cargarDetalle() {
    try {
      if (combinada) {
        caja = null;
        dibujarCombinada(await Sesion.api(URL_COMBINADA));
      } else {
        caja = await Sesion.api(URL_CAJAS + '/' + cajaId);
        dibujarDetalle(caja);
      }
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  // Saldo y resumen del mes: lo que comparten la caja de una red y la combinada
  function dibujarTotales(d) {
    const m = d.moneda;
    const saldo = Number(d.saldo);
    $('saldo').textContent = Formato.dinero(m, saldo);
    $('saldo').classList.toggle('monto-deuda', saldo < 0);
    $('saldo-aviso').hidden = saldo >= 0;

    $('titulo-mes').textContent = 'Resumen de ' + Formato.nombreMes(d.mes);
    $('mes-ingresos').textContent = '+ ' + Formato.dinero(m, d.ingresosMes);
    $('mes-descuentos').textContent = '− ' + Formato.dinero(m, d.descuentosMes);
    $('mes-retiros').textContent = '− ' + Formato.dinero(m, d.retirosMes);
  }

  function dibujarDetalle(detalle) {
    dibujarTotales(detalle);
    $('starlink-resumen').textContent = textoStarlink(detalle.descuento, detalle.moneda);
  }

  function textoStarlink(d, moneda) {
    return d.activo
      ? 'Starlink: ' + Formato.dinero(moneda, d.monto) + ' el día ' + d.dia
        + (d.proximaFecha ? ' · próximo: ' + Formato.fecha(d.proximaFecha) : '')
      : 'Starlink: pausado (no se descuenta)';
  }

  // Caja combinada: totales sumados y, arriba, el Starlink de cada red (costo y próximo pago)
  function dibujarCombinada(combinadaDatos) {
    dibujarTotales(combinadaDatos);
    $('starlink-redes').replaceChildren(...combinadaDatos.cajas.map((c) => {
      const d = c.descuento;
      const tarjeta = document.createElement('div');
      tarjeta.className = 'total';
      const red = document.createElement('span');
      red.className = 'total-etiqueta';
      red.textContent = c.redNombre;
      const valor = document.createElement('strong');
      valor.className = 'total-valor';
      valor.textContent = d.activo ? Formato.dinero(combinadaDatos.moneda, d.monto) + ' al mes' : 'Pausado';
      const detalle = document.createElement('span');
      detalle.className = 'total-detalle';
      detalle.textContent = d.activo
        ? 'Día ' + d.dia + (d.proximaFecha ? ' · próximo pago: ' + Formato.fecha(d.proximaFecha) : '')
        : 'No se descuenta';
      tarjeta.append(red, valor, detalle);
      return tarjeta;
    }));
  }

  // ---------- Historial ----------

  function moverMes(delta) {
    const [anio, mes] = (inputMes.value || Formato.mesActual()).split('-').map(Number);
    const fecha = new Date(anio, mes - 1 + delta, 1);
    inputMes.value = fecha.getFullYear() + '-' + String(fecha.getMonth() + 1).padStart(2, '0');
    verTodo = false;
    cargarHistorial();
  }

  async function cargarHistorial() {
    if (!inputMes.value) inputMes.value = Formato.mesActual();
    $('navegador-mes').hidden = verTodo;
    $('boton-ver-todo').textContent = verTodo ? 'Ver por mes' : 'Ver todo';
    $('mes-nombre').textContent = Formato.nombreMes(inputMes.value);

    const miCarga = ++numeroDeCarga;
    const base = combinada ? URL_CAJAS + '/combinada/movimientos' : URL_CAJAS + '/' + cajaId + '/movimientos';
    const url = base + (verTodo ? '' : '?mes=' + encodeURIComponent(inputMes.value));
    try {
      const historial = await Sesion.api(url);
      if (miCarga !== numeroDeCarga) return;
      dibujarHistorial(historial);
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  // createElement + textContent (nunca innerHTML)
  function dibujarHistorial(historial) {
    const m = historial.moneda;
    const filas = historial.movimientos.map((mov) => {
      const fila = document.createElement('tr');
      const suma = mov.tipo === 'INGRESO_PAGO';

      const celda = (texto, clase) => {
        const td = document.createElement('td');
        td.textContent = texto;
        if (clase) td.className = clase;
        return td;
      };
      const saldo = Number(mov.saldo);

      const acciones = document.createElement('td');
      if (mov.eliminable && esAdmin) {
        const boton = document.createElement('button');
        boton.type = 'button';
        boton.className = 'boton boton-secundario boton-compacto';
        boton.textContent = 'Eliminar';
        Iconos.en(boton, 'basura');
        boton.setAttribute('aria-label', 'Eliminar el retiro del ' + Formato.fecha(mov.fecha));
        boton.addEventListener('click', () => eliminarRetiro(mov, m));
        acciones.appendChild(boton);
      }

      const celdas = [
        celda(Formato.fecha(mov.fecha), 'sin-salto'),
        celda(TIPOS[mov.tipo] || mov.tipo, 'sin-salto'),
      ];
      if (combinada) celdas.push(celda(mov.redNombre, 'sin-salto'));
      celdas.push(
        celda(mov.descripcion),
        celda((suma ? '+ ' : '− ') + Formato.dinero(m, mov.monto), 'numero ' + (suma ? 'monto-ingreso' : 'monto-egreso')),
        celda(Formato.dinero(m, saldo), 'numero' + (saldo < 0 ? ' monto-deuda' : '')),
        celda(mov.hechoPor || 'Automático', 'sin-salto'),
        acciones,
      );
      fila.append(...celdas);
      return fila;
    });
    $('filas-historial').replaceChildren(...filas);
    $('tabla-historial').hidden = filas.length === 0;
    $('historial-vacio').hidden = filas.length > 0;
  }

  // ---------- Retiros ----------

  function abrirRetiro() {
    Sesion.ocultar(cajaExito);
    Sesion.ocultar($('error-retiro'));
    $('form-retiro').reset();
    $('retiro-fecha').value = Formato.hoy();
    $('retiro-fecha').max = Formato.hoy();
    $('panel-retiro').hidden = false;
    $('retiro-monto').focus();
  }

  function cerrarRetiro() {
    $('panel-retiro').hidden = true;
  }

  async function guardarRetiro(evento) {
    evento.preventDefault();
    const errorRetiro = $('error-retiro');
    Sesion.ocultar(errorRetiro);

    const monto = $('retiro-monto').value.trim();
    const fecha = $('retiro-fecha').value;
    const descripcion = $('retiro-descripcion').value.trim();
    const problemas = [];
    if (!monto || Number(monto) <= 0) problemas.push('El monto debe ser mayor que 0.');
    if (fecha && fecha > Formato.hoy()) problemas.push('La fecha no puede ser futura.');
    if (!descripcion) problemas.push('La descripción es obligatoria.');
    if (problemas.length > 0) {
      Sesion.mostrarMensaje(errorRetiro, 'Revisa los datos del retiro.', problemas);
      return;
    }

    const confirmado = await confirmar({
      titulo: 'Registrar retiro',
      texto: 'Se restarán ' + Formato.dinero(caja.moneda, monto) + ' de la caja de ' + caja.redNombre
        + ' con fecha ' + Formato.fecha(fecha || Formato.hoy()) + ': "' + descripcion + '".',
      boton: 'Sí, registrar retiro',
      peligro: false,
    });
    if (!confirmado) return;

    const boton = $('boton-guardar-retiro');
    boton.disabled = true;
    try {
      const detalle = await Sesion.api(URL_CAJAS + '/' + cajaId + '/retiros', {
        method: 'POST',
        body: { monto, fecha: fecha || null, descripcion },
      });
      caja = detalle;
      dibujarDetalle(detalle);
      cerrarRetiro();
      Sesion.mostrarMensaje(cajaExito, 'Retiro registrado.');
      await cargarHistorial();
    } catch (error) {
      Sesion.mostrarError(errorRetiro, error);
    } finally {
      boton.disabled = false;
    }
  }

  async function eliminarRetiro(mov, moneda) {
    const confirmado = await confirmar({
      titulo: 'Eliminar retiro',
      texto: 'Se eliminará el retiro de ' + Formato.dinero(moneda, mov.monto) + ' del '
        + Formato.fecha(mov.fecha) + ' ("' + mov.descripcion + '") y el dinero vuelve a la caja.',
      boton: 'Sí, eliminar',
      peligro: true,
    });
    if (!confirmado) return;
    try {
      // La caja del movimiento (en la combinada, cada fila es de una red distinta)
      await Sesion.api(URL_CAJAS + '/' + mov.cajaId + '/retiros/' + mov.id, { method: 'DELETE' });
      Sesion.mostrarMensaje(cajaExito, 'Retiro eliminado.');
      await Promise.all([cargarDetalle(), cargarHistorial()]);
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  // ---------- Pago del Starlink (script 016) ----------

  // Pagos de Starlink de la red de esta caja
  function urlRenovaciones() {
    return '/api/admin/redes/' + caja.redId + '/starlink/renovaciones';
  }

  function abrirRenovacion() {
    Sesion.ocultar($('error-renovacion'));
    $('form-renovacion').reset();
    $('renovacion-periodo').value = Formato.mesActual();
    $('renovacion-fecha').value = Formato.hoy();
    $('renovacion-monto').value = caja.descuento.monto ? Number(caja.descuento.monto).toFixed(2) : '';
    $('panel-renovacion').hidden = false;
    cargarRenovaciones();
    $('renovacion-monto').focus();
  }

  function cerrarRenovacion() {
    $('panel-renovacion').hidden = true;
    $('form-renovacion').reset();
    Sesion.ocultar($('error-renovacion'));
  }

  async function cargarRenovaciones() {
    try {
      const filas = await Sesion.api(urlRenovaciones());
      $('renovaciones-vacio').hidden = filas.length > 0;
      $('lista-renovaciones').replaceChildren(...filas.map((r) => {
        const item = document.createElement('li');
        item.className = 'fila';
        const titulo = document.createElement('strong');
        titulo.textContent = Formato.nombreMes(r.periodo) + ' · ' + Formato.dinero(caja.moneda, Number(r.monto));
        const detalle = document.createElement('small');
        detalle.textContent = 'Pagado el ' + Formato.fecha(r.fecha) + (r.registradoPor ? ' · ' + r.registradoPor : '');
        const boton = document.createElement('button');
        boton.type = 'button';
        boton.className = 'boton boton-peligro boton-compacto';
        boton.textContent = 'Eliminar';
        boton.addEventListener('click', () => eliminarRenovacion(r, boton));
        item.append(titulo, detalle, boton);
        return item;
      }));
    } catch (error) {
      Sesion.mostrarError($('error-renovacion'), error);
    }
  }

  async function guardarRenovacion(evento) {
    evento.preventDefault();
    const errorRenovacion = $('error-renovacion');
    Sesion.ocultar(errorRenovacion);
    Sesion.ocultar(cajaExito);

    const periodo = $('renovacion-periodo').value;
    const fecha = $('renovacion-fecha').value;
    const monto = $('renovacion-monto').value.trim();
    const problemas = [];
    if (!periodo) problemas.push('Indica el mes que cubre el pago.');
    if (!fecha) problemas.push('Indica la fecha en que pagaste.');
    else if (fecha > Formato.hoy()) problemas.push('La fecha del pago no puede ser futura.');
    if (monto === '' || Number(monto) <= 0) problemas.push('El monto debe ser mayor que 0.');
    if (problemas.length > 0) {
      Sesion.mostrarMensaje(errorRenovacion, 'Revisa los datos del pago.', problemas);
      return;
    }

    const boton = $('boton-guardar-renovacion');
    boton.disabled = true;
    try {
      await Sesion.api(urlRenovaciones(), { method: 'POST', body: { periodo, fecha, monto } });
      cerrarRenovacion();
      Sesion.mostrarMensaje(cajaExito, 'Pago de Starlink registrado como gasto de ' + caja.redNombre + '.');
      await Promise.all([cargarDetalle(), cargarHistorial()]);
    } catch (error) {
      Sesion.mostrarError(errorRenovacion, error);
    } finally {
      boton.disabled = false;
    }
  }

  async function eliminarRenovacion(renovacion, boton) {
    const confirmado = await confirmar({
      titulo: '¿Eliminar el pago de ' + Formato.nombreMes(renovacion.periodo) + '?',
      texto: 'Se quitará el gasto de la caja. Si el descuento automático de Starlink está activo, ese mes volverá a descontarse.',
      boton: 'Sí, eliminar',
      peligro: true,
    });
    if (!confirmado) return;
    boton.disabled = true;
    try {
      await Sesion.api(urlRenovaciones() + '/' + renovacion.id, { method: 'DELETE' });
      Sesion.mostrarMensaje(cajaExito, 'Pago de Starlink eliminado.');
      await Promise.all([cargarDetalle(), cargarHistorial(), cargarRenovaciones()]);
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
      boton.disabled = false;
    }
  }

  // ---------- Utilidades ----------

  // Ventana de confirmación con <dialog>. Devuelve true si se pulsó el botón de confirmar.
  function confirmar({ titulo, texto, boton, peligro }) {
    const dialogo = $('dialogo');
    $('dialogo-titulo').textContent = titulo;
    $('dialogo-texto').textContent = texto;
    $('dialogo-si').textContent = boton;
    $('dialogo-si').className = 'boton ' + (peligro ? 'boton-peligro' : 'boton-primario');
    dialogo.returnValue = '';
    return new Promise((resolver) => {
      dialogo.addEventListener('close', () => resolver(dialogo.returnValue === 'si'), { once: true });
      dialogo.showModal();
    });
  }
})();
