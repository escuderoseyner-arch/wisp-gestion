// Caja por red para ADMIN: saldo, resumen del mes, retiros, descuento mensual e historial.
// El saldo lo calcula el servidor sumando movimientos; aquí solo se muestra.

(() => {
  const datos = Sesion.requerir({ rol: document.body.dataset.rol });
  if (!datos) return; // ya se está redirigiendo
  // El OPERADOR ve la caja y registra retiros; no los elimina ni edita Starlink (el servidor lo valida igual)
  const esAdmin = datos.rol === 'ADMIN';

  const URL_CAJAS = '/api/admin/cajas';
  const TIPOS = {
    INGRESO_PAGO: 'Pago de cliente',
    DESCUENTO_MENSUAL: 'Starlink',
    RETIRO: 'Retiro',
  };
  const $ = (id) => document.getElementById(id);

  const cajaExito = $('exito');
  const cajaError = $('error');
  const inputMes = $('mes');

  let cajaId = null;
  let caja = null;          // detalle de la caja elegida
  let verTodo = false;      // historial completo en vez de un mes
  let numeroDeCarga = 0;    // descarta respuestas viejas si se cambia rápido de mes

  Sesion.cargarEmpresa();
  $('cerrar-sesion').addEventListener('click', Sesion.cerrar);
  $('red').addEventListener('change', () => elegirCaja(Number($('red').value)));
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
      const selector = $('red');
      selector.replaceChildren(...cajas.map((c) => {
        const opcion = document.createElement('option');
        opcion.value = c.id;
        opcion.textContent = c.redNombre;
        return opcion;
      }));
      $('vista').hidden = false;
      await elegirCaja(cajas[0].id);
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    } finally {
      $('cargando').hidden = true;
    }
  }

  async function elegirCaja(id) {
    cajaId = id;
    Sesion.ocultar(cajaExito);
    Sesion.ocultar(cajaError);
    cerrarRetiro();
    cerrarRenovacion();
    await Promise.all([cargarDetalle(), cargarHistorial()]);
  }

  async function cargarDetalle() {
    try {
      dibujarDetalle(await Sesion.api(URL_CAJAS + '/' + cajaId));
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  function dibujarDetalle(detalle) {
    caja = detalle;
    const m = detalle.moneda;
    const saldo = Number(detalle.saldo);
    $('saldo').textContent = Formato.dinero(m, saldo);
    $('saldo').classList.toggle('monto-deuda', saldo < 0);
    $('saldo-aviso').hidden = saldo >= 0;

    $('titulo-mes').textContent = 'Resumen de ' + Formato.nombreMes(detalle.mes);
    $('mes-ingresos').textContent = '+ ' + Formato.dinero(m, detalle.ingresosMes);
    $('mes-descuentos').textContent = '− ' + Formato.dinero(m, detalle.descuentosMes);
    $('mes-retiros').textContent = '− ' + Formato.dinero(m, detalle.retirosMes);

    const d = detalle.descuento;
    $('starlink-resumen').textContent = d.activo
      ? 'Starlink: ' + Formato.dinero(m, d.monto) + ' el día ' + d.dia
        + (d.proximaFecha ? ' · próximo: ' + Formato.fecha(d.proximaFecha) : '')
      : 'Starlink: pausado (no se descuenta)';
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
    const url = URL_CAJAS + '/' + cajaId + '/movimientos' + (verTodo ? '' : '?mes=' + encodeURIComponent(inputMes.value));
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

      fila.append(
        celda(Formato.fecha(mov.fecha), 'sin-salto'),
        celda(TIPOS[mov.tipo] || mov.tipo, 'sin-salto'),
        celda(mov.descripcion),
        celda((suma ? '+ ' : '− ') + Formato.dinero(m, mov.monto), 'numero ' + (suma ? 'monto-ingreso' : 'monto-egreso')),
        celda(Formato.dinero(m, saldo), 'numero' + (saldo < 0 ? ' monto-deuda' : '')),
        celda(mov.hechoPor || 'Automático', 'sin-salto'),
        acciones,
      );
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
      await Sesion.api(URL_CAJAS + '/' + cajaId + '/retiros/' + mov.id, { method: 'DELETE' });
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
