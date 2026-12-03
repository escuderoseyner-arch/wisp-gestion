// Clientes para ADMIN: lista con filtros, detalle con acciones y formulario
// (crear, editar y reasignar código). La vista se elige con el # de la URL:
//   (vacío)              -> lista
//   #nuevo               -> crear
//   #cliente/5           -> detalle
//   #cliente/5/editar    -> editar
//   #cliente/5/reasignar -> reasignar el código a otra persona
// Así el botón "atrás" del celular vuelve a la vista anterior.

(() => {
  const datosSesion = Sesion.requerir({ rol: document.body.dataset.rol });
  if (!datosSesion) return; // ya se está redirigiendo
  // El OPERADOR solo ve y registra pagos. El servidor lo valida igual; aquí solo se ocultan botones.
  const esAdmin = datosSesion.rol === 'ADMIN';

  const URL_CLIENTES = '/api/admin/clientes';
  const URL_PLANES_ACTIVOS = '/api/admin/planes?activos=true';
  const URL_REDES = '/api/admin/redes';

  const ETIQUETA_ESTADO = { ACTIVO: 'Activo', SUSPENDIDO: 'Suspendido', RETIRADO: 'Retirado' };
  const FORMATO_CODIGO = /^[A-Z]{1,4}-[A-Z0-9]{1,8}$/;
  const FORMATO_CELULAR = /^9\d{8}$/;
  const FORMATO_NOMBRE_COLA = /^[A-Za-z0-9][A-Za-z0-9._-]{0,39}$/;
  const FORMATO_IPV4 = /^((25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)\.){3}(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)$/;

  const $ = (id) => document.getElementById(id);
  const cajaExito = $('exito');
  const cajaError = $('error');
  const vistas = { lista: $('vista-lista'), detalle: $('vista-detalle'), formulario: $('vista-formulario') };

  // Mensaje de éxito para mostrar después de cambiar de vista
  let mensajePendiente = null;
  // Cliente abierto en el detalle (para las acciones)
  let clienteActual = null;
  // Formulario: { modo: 'crear' | 'editar' | 'reasignar', cliente }
  let estadoFormulario = null;
  // Planes activos (de todas las redes) para el formulario de migrar
  let planesParaMigrar = [];
  // Evita que una respuesta lenta de la lista pise a una más nueva
  let numeroDeCarga = 0;

  Sesion.cargarEmpresa();
  $('cerrar-sesion').addEventListener('click', Sesion.cerrar);
  configurarLista();
  configurarDetalle();
  $('form-cliente').addEventListener('submit', guardarFormulario);
  $('form-cliente').redId.addEventListener('change', alCambiarRed);
  window.addEventListener('hashchange', router);
  // Primero el selector de red (recuerda la última elegida), después la lista
  SelectorRed.iniciar($('selector-red'), cargarLista).finally(router);

  // =====================================================================
  // Navegación
  // =====================================================================

  async function router() {
    limpiarAvisos();
    ocultarPassword();
    if (mensajePendiente) {
      Sesion.mostrarMensaje(cajaExito, mensajePendiente);
      mensajePendiente = null;
    }

    const ruta = location.hash.replace(/^#/, '');
    let partes;
    if (!esAdmin && (ruta === 'nuevo' || /\/(editar|reasignar)$/.test(ruta))) return mostrarLista();
    if (ruta === 'nuevo') return abrirFormulario('crear');
    if ((partes = ruta.match(/^cliente\/(\d+)$/))) return mostrarDetalle(Number(partes[1]));
    if ((partes = ruta.match(/^cliente\/(\d+)\/editar$/))) return abrirFormulario('editar', Number(partes[1]));
    if ((partes = ruta.match(/^cliente\/(\d+)\/reasignar$/))) return abrirFormulario('reasignar', Number(partes[1]));
    return mostrarLista();
  }

  // Cambia de vista; si ya estamos en esa ruta, la recarga
  function irA(hash, mensaje) {
    mensajePendiente = mensaje || null;
    const actual = location.hash || '#';
    if (actual === hash) {
      router();
    } else {
      location.hash = hash;
    }
  }

  function mostrarVista(nombre) {
    Object.entries(vistas).forEach(([clave, seccion]) => {
      seccion.hidden = clave !== nombre;
    });
    window.scrollTo(0, 0);
  }

  // =====================================================================
  // Lista
  // =====================================================================

  function configurarLista() {
    let espera;
    $('filtro-buscar').addEventListener('input', () => {
      clearTimeout(espera);
      espera = setTimeout(cargarLista, 300); // espera a que deje de escribir
    });
    $('filtro-zona').addEventListener('change', cargarLista);
    $('filtro-estado').addEventListener('change', cargarLista);
    $('filtros').addEventListener('submit', (evento) => {
      evento.preventDefault(); // "Enter" en el buscador no recarga la página
      cargarLista();
    });
  }

  function mostrarLista() {
    mostrarVista('lista');
    cargarZonas(); // por si se creó una zona nueva
    cargarLista();
  }

  async function cargarLista() {
    const parametros = new URLSearchParams();
    const busqueda = $('filtro-buscar').value.trim();
    if (busqueda) parametros.set('q', busqueda);
    if ($('filtro-zona').value) parametros.set('zona', $('filtro-zona').value);
    if ($('filtro-estado').value) parametros.set('estado', $('filtro-estado').value);
    if (SelectorRed.redId() != null) parametros.set('redId', SelectorRed.redId());

    const miCarga = ++numeroDeCarga;
    try {
      const clientes = await Sesion.api(URL_CLIENTES + (parametros.toString() ? '?' + parametros : ''));
      if (miCarga !== numeroDeCarga) return; // llegó otra búsqueda más nueva
      $('lista-clientes').replaceChildren(...clientes.map(crearTarjeta));
      $('vacio').hidden = clientes.length > 0;
      $('contador').textContent = clientes.length === 1 ? '1 cliente' : clientes.length + ' clientes';
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    } finally {
      $('cargando').hidden = true;
    }
  }

  // Toda la tarjeta es un enlace al detalle. Siempre textContent, nunca innerHTML.
  function crearTarjeta(cliente) {
    const item = document.createElement('li');
    const enlace = document.createElement('a');
    enlace.className = 'tarjeta-cliente' + (cliente.estado === 'RETIRADO' ? ' inactivo' : '');
    enlace.href = '#cliente/' + cliente.id;

    const cabecera = document.createElement('div');
    cabecera.className = 'tarjeta-plan-cabecera';
    cabecera.append(crearSpan('codigo', cliente.codigo), crearEstado(cliente.estado));

    const nombre = document.createElement('h2');
    nombre.className = 'tarjeta-plan-nombre';
    nombre.textContent = cliente.nombres;

    const detalle = document.createElement('p');
    detalle.className = 'tarjeta-plan-velocidad';
    detalle.textContent = [cliente.zona || 'Sin zona', cliente.planNombre].join(' · ');

    const pago = document.createElement('p');
    pago.className = 'tarjeta-cliente-pago';
    pago.textContent = 'Paga el día ' + cliente.diaPago;

    enlace.append(cabecera, nombre, detalle, pago);
    item.appendChild(enlace);
    return item;
  }

  // Llena el filtro de zonas y las sugerencias del formulario
  async function cargarZonas() {
    try {
      const zonas = await Sesion.api(URL_CLIENTES + '/zonas');
      const filtro = $('filtro-zona');
      const seleccionada = filtro.value;
      filtro.replaceChildren(new Option('Todas', ''), ...zonas.map((z) => new Option(z, z)));
      filtro.value = zonas.includes(seleccionada) ? seleccionada : '';
      $('lista-zonas').replaceChildren(...zonas.map((z) => new Option(z)));
    } catch {
      // sin zonas el filtro queda en "Todas"
    }
  }

  // =====================================================================
  // Detalle
  // =====================================================================

  function configurarDetalle() {
    $('accion-suspender').addEventListener('click', (e) => accionSimple(e.currentTarget, 'suspender', 'Cliente suspendido.'));
    $('accion-reactivar').addEventListener('click', (e) => accionSimple(e.currentTarget, 'reactivar', 'Cliente reactivado.'));
    $('accion-retirar').addEventListener('click', retirar);
    $('boton-crear-cuenta').addEventListener('click', (e) => ponerPassword(e.currentTarget, 'crear'));
    $('boton-restablecer').addEventListener('click', (e) => ponerPassword(e.currentTarget, 'restablecer'));
    $('boton-copiar').addEventListener('click', copiarMensaje);
    $('boton-ocultar-password').addEventListener('click', ocultarPassword);
    $('boton-registrar-pago').addEventListener('click', registrarPago);
    $('boton-cambiar-usuario').addEventListener('click', abrirFormularioUsuario);
    $('boton-cancelar-usuario').addEventListener('click', cerrarFormularioUsuario);
    $('form-usuario').addEventListener('submit', cambiarUsuario);
    $('accion-migrar').addEventListener('click', abrirFormularioMigrar);
    $('boton-cancelar-migrar').addEventListener('click', cerrarFormularioMigrar);
    $('form-migrar').addEventListener('submit', migrarCliente);
    $('form-migrar').redId.addEventListener('change', alCambiarRedMigrar);
    $('boton-cortar').addEventListener('click', () => cortarOReconectar(true));
    $('boton-reconectar').addEventListener('click', () => cortarOReconectar(false));
    $('boton-actualizar-mikrotik').addEventListener('click', () => {
      if (clienteActual) cargarConexion(clienteActual.id);
    });
  }

  // ---------- Conexión en el MikroTik ----------

  const ETIQUETA_CONEXION = { CONECTADO: 'Conectado', SIN_CONEXION: 'Sin conexión', SIN_DATOS: 'Sin datos recientes' };
  const CLASE_CONEXION = { CONECTADO: 'estado-activo', SIN_CONEXION: 'estado-vencido', SIN_DATOS: 'estado-inactivo' };
  const ETIQUETA_ESTADO_ACCION = {
    PENDIENTE: 'pendiente (esperando al MikroTik)', ENVIADA: 'enviada, esperando confirmación',
    APLICADA: 'aplicado', ERROR: 'con error', REEMPLAZADA: 'reemplazado por un cambio más nuevo',
  };
  const INTERVALO_REVISION_CORTE_MS = 10000;
  let temporizadorConexion = null;

  async function cargarConexion(clienteId) {
    clearTimeout(temporizadorConexion);
    const cajaErrorMikrotik = $('error-mikrotik');
    Sesion.ocultar(cajaErrorMikrotik);
    try {
      const estado = await Sesion.api(URL_CLIENTES + '/' + clienteId + '/cola');
      if (!clienteActual || clienteActual.id !== clienteId) return; // se cambió de cliente mientras cargaba
      dibujarConexion(estado);
      // Mientras el corte o la reconexión no se confirme, se revisa cada 10 segundos
      const pendiente = estado.ultimoCorte
        && (estado.ultimoCorte.estado === 'PENDIENTE' || estado.ultimoCorte.estado === 'ENVIADA');
      if (pendiente && !$('vista-detalle').hidden) {
        temporizadorConexion = setTimeout(() => cargarConexion(clienteId), INTERVALO_REVISION_CORTE_MS);
      }
    } catch (error) {
      Sesion.mostrarError(cajaErrorMikrotik, error);
    }
  }

  function dibujarConexion(estado) {
    const cola = estado.cola;
    const r = cola && cola.reportado;
    const insignia = $('mikrotik-conexion');
    insignia.hidden = !estado.conexion;
    if (estado.conexion) {
      insignia.className = 'estado ' + CLASE_CONEXION[estado.conexion];
      insignia.textContent = ETIQUETA_CONEXION[estado.conexion];
    }

    const consumo = estado.consumoMes;
    const filas = [
      ['Red', estado.nombreRed + (estado.modoRed === 'CONTROL' ? '' : ' (solo lectura)')],
      ['Cola', cola ? cola.nombre + ' · ' + cola.deseado.maxLimit + (cola.deseado.deshabilitada ? ' · deshabilitada' : '') : null],
      ['Velocidad actual', r && r.existe && r.rateSubidaBps !== null
        ? '↓ ' + Formato.velocidad(r.rateBajadaBps) + ' · ↑ ' + Formato.velocidad(r.rateSubidaBps) : null],
      ['Consumo del mes', '↓ ' + Formato.bytes(consumo.bytesBajada) + ' · ↑ ' + Formato.bytes(consumo.bytesSubida)],
      ['Última actualización', r ? Formato.fechaHora(r.reportadoEn) : 'El MikroTik aún no reporta esta cola'],
      ['Corte manual', estado.corteManual ? 'Sí' : 'No'],
    ];
    if (estado.ultimoCorte) {
      const u = estado.ultimoCorte;
      filas.push(['Último ' + (u.motivo === 'CORTE' ? 'corte' : 'reconexión'),
        ETIQUETA_ESTADO_ACCION[u.estado] + (u.error ? ' — ' + u.error : '')]);
    }
    if (cola && cola.diferencias.length > 0) {
      filas.push(['Diferencias', cola.diferencias.join(' · ')]);
    }
    $('mikrotik-datos').replaceChildren(...filas.map(([etiqueta, valor]) => crearDato(etiqueta, valor)));

    const control = estado.modoRed === 'CONTROL';
    const vigente = clienteActual.estado !== 'RETIRADO';
    $('boton-cortar').hidden = !vigente || estado.corteManual;
    $('boton-reconectar').hidden = !vigente || !estado.corteManual;
    $('boton-cortar').disabled = !control;
    $('boton-reconectar').disabled = !control;

    let nota = '';
    if (!control) nota = 'La red está en Solo lectura: para cortar o reconectar, cámbiala a Control en “Redes”.';
    else if (estado.corteManual && clienteActual.estado === 'SUSPENDIDO') {
      nota = 'Aunque lo reconectes, su cola seguirá deshabilitada mientras esté suspendido.';
    }
    $('mikrotik-nota').textContent = nota;
    $('mikrotik-nota').hidden = !nota;
  }

  async function cortarOReconectar(cortar) {
    const c = clienteActual;
    if (!c) return;
    const confirmado = await confirmar({
      titulo: (cortar ? '¿Cortar el internet de ' : '¿Reconectar a ') + c.codigo + '?',
      texto: cortar
        ? 'Su cola se deshabilitará en el MikroTik real en la próxima consulta del router. Se mantiene hasta que lo reconectes.'
        : 'Su cola se volverá a habilitar en el MikroTik real en la próxima consulta del router (si está activo).',
      boton: cortar ? 'Sí, cortar' : 'Sí, reconectar',
    });
    if (!confirmado) return;
    limpiarAvisos();
    const boton = $(cortar ? 'boton-cortar' : 'boton-reconectar');
    boton.disabled = true;
    try {
      dibujarConexion(await Sesion.api(URL_CLIENTES + '/' + c.id + '/' + (cortar ? 'cortar' : 'reconectar'), { method: 'POST' }));
      Sesion.mostrarMensaje(cajaExito, cortar
        ? 'Corte enviado. Se aplicará cuando el MikroTik consulte.'
        : 'Reconexión enviada. Se aplicará cuando el MikroTik consulte.');
      cargarConexion(c.id);
    } catch (error) {
      Sesion.mostrarError($('error-mikrotik'), error);
      boton.disabled = false;
    }
  }

  // ---------- Pagos del cliente ----------

  // Plantilla y código de país para "Recordar": se piden una sola vez
  let configuracion = null;

  async function cargarPagos(clienteId) {
    try {
      if (!configuracion) configuracion = Sesion.api('/api/admin/configuracion');
      const [cuenta, config] = await Promise.all([
        Sesion.api(Pagos.URL_PAGOS + '/cliente/' + clienteId),
        configuracion,
      ]);
      if (!clienteActual || clienteActual.id !== clienteId) return; // ya se abrió otro cliente
      dibujarPagos(cuenta, config);
    } catch (error) {
      configuracion = null; // se vuelve a intentar la próxima vez
      Sesion.mostrarError(cajaError, error);
    }
  }

  // Qué recordar: lo que falta de los meses vencidos; si no tiene, lo que falta del mes actual
  function botonRecordar(cuenta, config) {
    if (clienteActual.estado === 'RETIRADO') return null;
    let periodos = cuenta.meses.filter((m) => m.estado === 'VENCIDO').map((m) => m.periodo);
    let monto = cuenta.deudaVencida;
    if (periodos.length === 0) {
      const actual = cuenta.meses.find((m) => m.periodo === Formato.mesActual() && m.estado === 'PENDIENTE');
      if (!actual) return null;
      periodos = [actual.periodo];
      monto = actual.pendiente;
    }
    return Pagos.crearBotonRecordar({
      plantilla: config.plantillaRecordatorio,
      codigoPais: config.codigoPais,
      moneda: cuenta.moneda,
      celular: clienteActual.celular,
      nombre: clienteActual.nombres,
      periodos,
      monto,
    });
  }

  function dibujarPagos(cuenta, config) {
    const moneda = cuenta.moneda;
    $('pagos-acciones').querySelectorAll('.boton-whatsapp').forEach((b) => b.remove());
    const recordar = botonRecordar(cuenta, config);
    if (recordar) $('pagos-acciones').prepend(recordar);

    // Arriba: total que debe o saldo a favor
    let resumen;
    if (Number(cuenta.totalPendiente) > 0) {
      resumen = 'Debe ' + Pagos.dinero(moneda, cuenta.totalPendiente) + '.';
      if (cuenta.mesesVencidos > 0) {
        resumen += ' Vencido: ' + Pagos.dinero(moneda, cuenta.deudaVencida) + ' ('
          + cuenta.mesesVencidos + (cuenta.mesesVencidos === 1 ? ' mes' : ' meses') + ').';
      }
    } else if (Number(cuenta.saldoAFavor) > 0) {
      resumen = 'Al día. Saldo a favor: ' + Pagos.dinero(moneda, cuenta.saldoAFavor) + '.';
    } else {
      resumen = 'Al día.';
    }
    $('pagos-resumen').textContent = resumen;
    $('pagos-resumen').classList.toggle('con-deuda', cuenta.mesesVencidos > 0);
    $('boton-registrar-pago').hidden = false;

    // Meses: cargo, abonado y pendiente de cada uno, el más reciente primero
    $('pagos-meses').replaceChildren(...cuenta.meses.map((mes) => {
      const partes = [Pagos.textoCargo(moneda, mes)];
      mes.ajustes.forEach((a) => {
        partes.push((Number(a.monto) < 0 ? 'Descuento ' : 'Recargo ')
          + Pagos.dinero(moneda, Math.abs(Number(a.monto))) + ': ' + a.motivo);
      });
      if (Number(mes.pendiente) > 0) partes.push(Pagos.textoVence(mes));

      const lado = document.createElement('div');
      lado.className = 'fila-acciones';
      lado.appendChild(Pagos.crearEstadoMes(mes.estado));
      if (esAdmin) {
        const ajustar = document.createElement('button');
        ajustar.type = 'button';
        ajustar.className = 'boton boton-secundario boton-compacto';
        ajustar.textContent = 'Ajustar';
        ajustar.setAttribute('aria-label', 'Ajuste o descuento de ' + Pagos.nombreMes(mes.periodo));
        ajustar.addEventListener('click', () => ajustarMes(mes, moneda));
        lado.appendChild(ajustar);
      }
      return crearFila(Pagos.nombreMes(mes.periodo), partes.join(' · '), lado);
    }));
    $('pagos-meses-vacio').hidden = cuenta.meses.length > 0;

    // Historial: cada abono, a qué meses se aplicó y su botón para eliminarlo si se registró por error
    $('pagos-historial').replaceChildren(...cuenta.historial.map((pago) => {
      const partes = [
        Pagos.fecha(pago.fechaPago),
        Pagos.METODOS[pago.metodo],
        'registró ' + pago.registradoPor,
      ];
      if (pago.aplicadoA.length > 0) {
        partes.push('Cubrió ' + pago.aplicadoA.map((a) => Pagos.nombreMes(a.periodo) + ' ('
          + Pagos.dinero(moneda, a.monto) + ')').join(', '));
      }
      if (Number(pago.aFavor) > 0) partes.push(Pagos.dinero(moneda, pago.aFavor) + ' a favor');
      if (pago.observacion) partes.push(pago.observacion);
      const titulo = 'Abono de ' + Pagos.dinero(moneda, pago.monto);

      if (!esAdmin) return crearFila(titulo, partes.join(' · '), document.createElement('span'));
      const eliminar = document.createElement('button');
      eliminar.type = 'button';
      eliminar.className = 'boton boton-secundario boton-compacto';
      eliminar.textContent = 'Eliminar';
      Iconos.en(eliminar, 'basura');
      eliminar.setAttribute('aria-label', 'Eliminar el abono de ' + Pagos.dinero(moneda, pago.monto)
        + ' del ' + Pagos.fecha(pago.fechaPago));
      eliminar.addEventListener('click', () => eliminarPago(pago, moneda, eliminar));
      return crearFila(titulo, partes.join(' · '), eliminar);
    }));
    $('pagos-historial-vacio').hidden = cuenta.historial.length > 0;
  }

  function crearFila(titulo, detalle, extra) {
    const item = document.createElement('li');
    item.className = 'fila';
    const texto = document.createElement('div');
    texto.className = 'fila-texto';
    const fuerte = document.createElement('strong');
    fuerte.textContent = titulo;
    const pequeno = document.createElement('small');
    pequeno.textContent = detalle;
    texto.append(fuerte, pequeno);
    item.append(texto, extra);
    return item;
  }

  async function registrarPago() {
    limpiarAvisos();
    const id = clienteActual.id;
    try {
      if (await Pagos.abrirFormulario(id)) {
        Sesion.mostrarMensaje(cajaExito, 'Pago registrado.');
        await cargarPagos(id);
      }
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  async function ajustarMes(mes, moneda) {
    limpiarAvisos();
    try {
      if (await Pagos.abrirAjuste(mes, moneda)) {
        Sesion.mostrarMensaje(cajaExito, 'Ajuste de ' + Pagos.nombreMes(mes.periodo) + ' guardado.');
        await cargarPagos(clienteActual.id);
      }
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  async function eliminarPago(pago, moneda, boton) {
    const descripcion = 'el abono de ' + Pagos.dinero(moneda, pago.monto) + ' del ' + Pagos.fecha(pago.fechaPago);
    const confirmado = await confirmar({
      titulo: '¿Eliminar ' + descripcion + '?',
      texto: 'Úsalo solo si se registró por error. Los meses que cubría volverán a quedar pendientes'
        + ' y sale de la caja.',
      boton: 'Sí, eliminar',
    });
    if (!confirmado) return;

    limpiarAvisos();
    boton.disabled = true;
    try {
      await Sesion.api(Pagos.URL_PAGOS + '/' + pago.id, { method: 'DELETE' });
      Sesion.mostrarMensaje(cajaExito, 'Se eliminó ' + descripcion + '.');
      await cargarPagos(clienteActual.id);
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
      boton.disabled = false;
    }
  }

  // ---------- Cambiar usuario de acceso ----------

  function abrirFormularioUsuario() {
    limpiarAvisos();
    Sesion.ocultar($('error-usuario'));
    $('nuevo-usuario').value = clienteActual.cuenta.username;
    $('form-usuario').hidden = false;
    $('cuenta-botones').hidden = true;
    $('nuevo-usuario').focus();
    $('nuevo-usuario').select();
  }

  function cerrarFormularioUsuario() {
    $('form-usuario').hidden = true;
    $('cuenta-botones').hidden = false;
    $('nuevo-usuario').value = '';
  }

  async function cambiarUsuario(evento) {
    evento.preventDefault();
    const cajaErrorUsuario = $('error-usuario');
    Sesion.ocultar(cajaErrorUsuario);
    const c = clienteActual;
    const username = $('nuevo-usuario').value.trim();

    if (!/^[A-Za-z0-9._-]{3,50}$/.test(username)) {
      Sesion.mostrarMensaje(cajaErrorUsuario,
        'El usuario debe tener de 3 a 50 caracteres: letras sin tildes, números, punto, guion o guion bajo.');
      return;
    }
    if (username === c.cuenta.username) {
      cerrarFormularioUsuario();
      return;
    }

    const confirmado = await confirmar({
      titulo: '¿Cambiar el usuario?',
      texto: c.nombres + ' tendrá que ingresar con "' + username + '" en lugar de "' + c.cuenta.username
        + '". Su contraseña no cambia. Avísale del cambio.',
      boton: 'Sí, cambiar',
    });
    if (!confirmado) return;

    const boton = $('boton-guardar-usuario');
    boton.disabled = true;
    try {
      dibujarDetalle(await Sesion.api(URL_CLIENTES + '/' + c.id + '/cuenta/usuario', {
        method: 'PUT',
        body: { username },
      }));
      Sesion.mostrarMensaje(cajaExito, 'Usuario cambiado a "' + username + '".');
    } catch (error) {
      Sesion.mostrarError(cajaErrorUsuario, error);
    } finally {
      boton.disabled = false;
    }
  }

  // ---------- Migrar a otra red ----------

  // Solo un cliente activo y que tenga red puede migrar
  function puedeMigrar(cliente) {
    return Boolean(cliente) && cliente.estado === 'ACTIVO' && Boolean(cliente.red);
  }

  async function abrirFormularioMigrar() {
    limpiarAvisos();
    const c = clienteActual;
    const form = $('form-migrar');
    form.reset();
    Sesion.ocultar($('error-migrar'));
    try {
      const [redes, planes] = await Promise.all([Sesion.api(URL_REDES), Sesion.api(URL_PLANES_ACTIVOS)]);
      const otras = redes.filter((r) => r.id !== c.red.id);
      if (otras.length === 0) {
        Sesion.mostrarError(cajaError, 'No hay otra red a la que migrarlo. Crea la red nueva primero.');
        return;
      }
      planesParaMigrar = planes;
      form.redId.replaceChildren(new Option('Elige una red', ''), ...otras.map((r) => new Option(r.nombre, r.id)));
      llenarPlanesMigrar(null);
      $('accion-migrar').hidden = true;
      $('panel-migrar').hidden = false;
      form.redId.focus({ preventScroll: true });
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  function cerrarFormularioMigrar() {
    $('panel-migrar').hidden = true;
    $('form-migrar').reset();
    Sesion.ocultar($('error-migrar'));
    $('accion-migrar').hidden = !puedeMigrar(clienteActual);
  }

  // Planes de la red elegida y los de todas las redes. Pre-selecciona el plan actual si existe allí.
  function llenarPlanesMigrar(redId) {
    const select = $('form-migrar').planId;
    if (!redId) {
      select.replaceChildren(new Option('Elige una red primero', ''));
      return;
    }
    const disponibles = planesParaMigrar.filter((p) => p.redId == null || p.redId === redId);
    select.replaceChildren(new Option('Elige un plan', ''),
      ...disponibles.map((p) => new Option(p.nombre + ' · ' + Formato.monto(p.precio), p.id)));
    if (disponibles.some((p) => p.id === clienteActual.plan.id)) select.value = clienteActual.plan.id;
  }

  // Al elegir la red: sus planes y el siguiente código libre de esa red
  async function alCambiarRedMigrar() {
    const form = $('form-migrar');
    const redId = form.redId.value ? Number(form.redId.value) : null;
    Sesion.ocultar($('error-migrar'));
    form.nuevoCodigo.value = '';
    llenarPlanesMigrar(redId);
    if (!redId) return;
    try {
      const sugerido = await Sesion.api(URL_CLIENTES + '/siguiente-codigo?redId=' + redId);
      // Si mientras esperábamos eligió otra red, no pisamos su elección
      if (Number(form.redId.value) === redId) form.nuevoCodigo.value = sugerido.codigo;
    } catch (error) {
      Sesion.mostrarError($('error-migrar'), error);
    }
  }

  async function migrarCliente(evento) {
    evento.preventDefault();
    const cajaErrorMigrar = $('error-migrar');
    Sesion.ocultar(cajaErrorMigrar);
    const c = clienteActual;
    const form = $('form-migrar');
    const redId = form.redId.value ? Number(form.redId.value) : null;
    const planId = form.planId.value ? Number(form.planId.value) : null;
    const nuevoCodigo = form.nuevoCodigo.value.trim().toUpperCase();
    const nuevaIp = form.nuevaIp.value.trim();

    if (!redId) {
      Sesion.mostrarMensaje(cajaErrorMigrar, 'Elige la red nueva.');
      return;
    }
    if (!FORMATO_CODIGO.test(nuevoCodigo)) {
      Sesion.mostrarMensaje(cajaErrorMigrar, 'El código debe tener el prefijo de la red nueva y letras o números (ej: CP-10).');
      return;
    }
    if (nuevaIp && !FORMATO_IPV4.test(nuevaIp)) {
      Sesion.mostrarMensaje(cajaErrorMigrar, 'La IP no es una IPv4 válida (ej: 192.168.2.20).');
      return;
    }
    if (!planId) {
      Sesion.mostrarMensaje(cajaErrorMigrar, 'Elige un plan.');
      return;
    }

    const nombreRedNueva = form.redId.selectedOptions[0].textContent;
    const confirmado = await confirmar({
      titulo: '¿Migrar a ' + c.nombres + ' a ' + nombreRedNueva + '?',
      texto: 'Pasará de ' + c.red.nombre + ' (' + c.codigo + ') a ' + nombreRedNueva + ' (' + nuevoCodigo + '). '
        + 'Sus pagos se conservan. Su cola en ' + c.red.nombre + ' se desactiva.',
      boton: 'Sí, migrar',
    });
    if (!confirmado) return;

    const redAnterior = c.red.nombre;
    const codigoAnterior = c.codigo;
    const boton = $('boton-guardar-migrar');
    boton.disabled = true;
    try {
      const actualizado = await Sesion.api(URL_CLIENTES + '/' + c.id + '/migrar', {
        method: 'POST',
        body: { redId, nuevoCodigo, nuevaIp: nuevaIp || null, planId },
      });
      dibujarDetalle(actualizado);
      Sesion.mostrarMensaje(cajaExito, 'Cliente migrado de ' + redAnterior + ' (' + codigoAnterior + ') a '
        + actualizado.red.nombre + ' (' + actualizado.codigo + ').');
    } catch (error) {
      Sesion.mostrarError(cajaErrorMigrar, error);
    } finally {
      boton.disabled = false;
    }
  }

  async function mostrarDetalle(id) {
    mostrarVista('detalle');
    clienteActual = null;
    try {
      dibujarDetalle(await Sesion.api(URL_CLIENTES + '/' + id));
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  function dibujarDetalle(cliente) {
    clienteActual = cliente;
    const retirado = cliente.estado === 'RETIRADO';

    $('det-codigo').textContent = cliente.codigo;
    $('det-nombre').textContent = cliente.nombres;
    const estado = $('det-estado');
    estado.className = 'estado estado-' + cliente.estado.toLowerCase();
    estado.textContent = ETIQUETA_ESTADO[cliente.estado];

    // Etiqueta de migración (solo si alguna vez cambió de red)
    const migrado = $('det-migracion');
    migrado.hidden = !cliente.migracion;
    migrado.textContent = cliente.migracion
      ? 'Migrado desde ' + cliente.migracion.redAnterior + ' el ' + formatearFecha(cliente.migracion.fecha)
      : '';

    const plan = cliente.plan.nombre + ' · ' + Formato.monto(cliente.plan.precio) + ' / mes'
      + (cliente.plan.activo ? '' : ' (plan desactivado)');
    const filas = [
      ['Celular', cliente.celular],
      ['Zona', cliente.zona],
      ['Referencia', cliente.referencia],
      ['Plan', plan],
      ['Día de pago', 'Día ' + cliente.diaPago + ' de cada mes'],
      ['Fecha de inicio', formatearFecha(cliente.fechaInicio)],
      ['IP', cliente.ip],
      ['Red', cliente.red ? cliente.red.nombre : null],
      ['Cola', cliente.red ? cliente.nombreCola : null],
      ['Aviso por Wi-Fi', cliente.red ? (cliente.sinAviso ? 'No se le muestra' : 'Sí, cuando le toque pagar') : null],
    ];
    if (retirado) filas.push(['Fecha de retiro', formatearFecha(cliente.fechaRetiro)]);
    $('det-datos').replaceChildren(...filas.map(([etiqueta, valor]) => crearDato(etiqueta, valor)));

    // Cuenta del portal
    const cuenta = cliente.cuenta;
    $('cuenta-datos').hidden = !cuenta;
    let textoCuenta = '';
    if (cuenta) {
      $('cuenta-usuario').textContent = cuenta.username;
      $('cuenta-estado').textContent = (cuenta.activa ? 'Activa' : 'Desactivada')
        + (cuenta.debeCambiarPassword && cuenta.activa ? ' · aún no cambia su contraseña inicial' : '');
    } else if (retirado) {
      textoCuenta = 'No tiene cuenta.';
    } else if (cliente.celular) {
      textoCuenta = 'Todavía no tiene cuenta. Su usuario inicial será su celular.';
    } else {
      textoCuenta = 'Agrega un celular al cliente para poder crearle una cuenta.';
    }
    $('cuenta-texto').textContent = textoCuenta;
    $('cuenta-texto').hidden = !textoCuenta;
    $('boton-crear-cuenta').hidden = retirado || Boolean(cuenta) || !cliente.celular;
    $('boton-restablecer').hidden = retirado || !cuenta;
    $('boton-cambiar-usuario').hidden = retirado || !cuenta;
    cerrarFormularioUsuario();
    cerrarFormularioMigrar();
    cargarPagos(cliente.id);

    // Acciones: un retirado ya no se modifica
    $('panel-acciones').hidden = retirado;
    $('accion-editar').href = '#cliente/' + cliente.id + '/editar';
    $('accion-reasignar').href = '#cliente/' + cliente.id + '/reasignar';
    $('accion-suspender').hidden = cliente.estado !== 'ACTIVO';
    $('accion-reactivar').hidden = cliente.estado !== 'SUSPENDIDO';
    document.querySelectorAll('#vista-detalle button').forEach((b) => { b.disabled = false; });

    // Conexión en el MikroTik: solo si está en una red
    clearTimeout(temporizadorConexion);
    $('panel-mikrotik').hidden = !cliente.red;
    $('mikrotik-datos').replaceChildren();
    if (cliente.red) cargarConexion(cliente.id);
  }

  // Suspender y reactivar: se pueden deshacer, así que no piden confirmación
  async function accionSimple(boton, accion, mensaje) {
    limpiarAvisos();
    boton.disabled = true;
    try {
      dibujarDetalle(await Sesion.api(URL_CLIENTES + '/' + clienteActual.id + '/' + accion, { method: 'POST' }));
      Sesion.mostrarMensaje(cajaExito, mensaje);
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
      boton.disabled = false;
    }
  }

  async function retirar() {
    const c = clienteActual;
    const confirmado = await confirmar({
      titulo: '¿Retirar a ' + c.codigo + '?',
      texto: c.nombres + ' quedará como RETIRADO desde hoy'
        + (c.cuenta ? ' y su cuenta del portal se desactivará' : '')
        + '. Su historial se conserva. Esta acción no se puede deshacer.',
      boton: 'Sí, retirar',
    });
    if (!confirmado) return;
    await accionSimple($('accion-retirar'), 'retirar', 'Cliente ' + c.codigo + ' retirado.');
  }

  // ---------- Cuenta del portal ----------

  // El admin escribe la contraseña inicial (o la genera); el cliente debe cambiarla al entrar
  async function ponerPassword(boton, tipo) {
    const c = clienteActual;
    const restablecer = tipo === 'restablecer';
    const password = await Clave.pedir({
      titulo: restablecer ? 'Restablecer la contraseña de ' + c.nombres : 'Crear la cuenta de ' + c.nombres,
      texto: restablecer
        ? 'Su contraseña actual dejará de funcionar, se cerrará su sesión y su cuenta se desbloquea. Al entrar deberá cambiarla.'
        : 'Escribe su contraseña inicial. Al entrar por primera vez deberá cambiarla.',
      boton: restablecer ? 'Restablecer' : 'Crear cuenta',
    });
    if (password === null) return;

    limpiarAvisos();
    boton.disabled = true;
    try {
      const ruta = URL_CLIENTES + '/' + c.id + '/cuenta' + (restablecer ? '/restablecer-password' : '');
      const cuenta = await Sesion.api(ruta, { method: 'POST', body: { password } });
      mostrarPassword(c, cuenta.username, password);
      // Se recarga el detalle para ver el estado de la cuenta, sin borrar la contraseña de la pantalla
      dibujarDetalle(await Sesion.api(URL_CLIENTES + '/' + c.id));
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
      boton.disabled = false;
    }
  }

  function mostrarPassword(cliente, username, password) {
    $('pass-usuario').textContent = username;
    $('pass-valor').textContent = password;
    $('pass-mensaje').value = 'Hola ' + cliente.nombres + ', ya puedes ver tu servicio de internet en '
      + location.origin + '/login.html\nUsuario: ' + username
      + '\nContraseña: ' + password
      + '\nAl ingresar te pedirá crear una contraseña nueva.';
    $('panel-password').hidden = false;
    $('panel-password').scrollIntoView({ block: 'start', behavior: 'smooth' });
  }

  // La contraseña se borra de la página: no queda guardada en ningún lado
  function ocultarPassword() {
    $('panel-password').hidden = true;
    $('pass-usuario').textContent = '';
    $('pass-valor').textContent = '';
    $('pass-mensaje').value = '';
  }

  async function copiarMensaje() {
    const texto = $('pass-mensaje');
    try {
      await navigator.clipboard.writeText(texto.value);
      Sesion.mostrarMensaje(cajaExito, 'Mensaje copiado. Pégalo en WhatsApp.');
    } catch {
      // El portapapeles solo funciona en https o localhost: se selecciona el texto para copiarlo a mano
      texto.focus();
      texto.select();
      Sesion.mostrarMensaje(cajaExito, 'Mantén presionado el texto seleccionado y elige "Copiar".');
    }
  }

  // =====================================================================
  // Formulario: crear, editar y reasignar
  // =====================================================================

  async function abrirFormulario(modo, id) {
    mostrarVista('formulario');
    const form = $('form-cliente');
    form.reset();
    // Al reasignar, la persona nueva empieza con el aviso normal (se puede cambiar luego en "Editar")
    form.sinAviso.closest('.campo').hidden = modo === 'reasignar';
    Sesion.ocultar($('error-formulario'));
    form.hidden = true; // hasta tener los datos
    estadoFormulario = null;

    try {
      // El orden de las variables debe coincidir con el de las promesas (cargarZonas no devuelve nada)
      const [planes, cliente, sugerido, , redes] = await Promise.all([
        Sesion.api(URL_PLANES_ACTIVOS),
        id ? Sesion.api(URL_CLIENTES + '/' + id) : null,
        modo === 'crear' ? Sesion.api(URL_CLIENTES + '/siguiente-codigo') : null,
        cargarZonas(),
        Sesion.api(URL_REDES),
      ]);
      if (cliente && cliente.estado === 'RETIRADO') {
        irA('#cliente/' + cliente.id);
        return;
      }
      estadoFormulario = { modo, cliente, planes, codigoSugerido: sugerido ? sugerido.codigo : null };
      form.redId.replaceChildren(new Option('Ninguna', ''), ...redes.map((r) => new Option(r.nombre, r.id)));
      prepararFormulario(modo, cliente, sugerido);
      form.hidden = false;
      (modo === 'editar' ? form.codigo : form.nombres).focus({ preventScroll: true });
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    }
  }

  // Planes activos de la red elegida más los "de todas las redes". Al editar se agrega el plan actual
  // aunque esté desactivado o sea de otra red (conservarlo siempre se permite).
  function llenarPlanes() {
    const form = $('form-cliente');
    const { modo, cliente, planes } = estadoFormulario;
    const redId = form.redId.value ? Number(form.redId.value) : null;
    const elegido = form.planId.value;
    const disponibles = planes.filter((p) => p.redId == null || p.redId === redId);
    const opciones = disponibles.map((p) => new Option(p.nombre + ' · ' + Formato.monto(p.precio), p.id));
    if (modo === 'editar' && !disponibles.some((p) => p.id === cliente.plan.id)) {
      opciones.unshift(new Option(cliente.plan.nombre + ' (plan actual)', cliente.plan.id));
    }
    form.planId.replaceChildren(new Option('Elige un plan', ''), ...opciones);
    if ([...form.planId.options].some((o) => o.value === elegido)) form.planId.value = elegido;
  }

  // Al cambiar la red: sus planes y, en un cliente nuevo, el código sugerido con el prefijo de esa red
  async function alCambiarRed() {
    llenarPlanes();
    const form = $('form-cliente');
    if (!estadoFormulario || estadoFormulario.modo !== 'crear') return;
    if (form.codigo.value.trim().toUpperCase() !== estadoFormulario.codigoSugerido) return; // lo escribió a mano
    try {
      const url = URL_CLIENTES + '/siguiente-codigo' + (form.redId.value ? '?redId=' + form.redId.value : '');
      const sugerido = await Sesion.api(url);
      estadoFormulario.codigoSugerido = sugerido.codigo;
      form.codigo.value = sugerido.codigo;
    } catch {
      // se queda el código anterior
    }
  }

  function prepararFormulario(modo, cliente, sugerido) {
    const form = $('form-cliente');
    const volver = cliente ? '#cliente/' + cliente.id : '#';
    $('form-volver').href = volver;
    $('boton-cancelar').href = volver;

    form.redId.value = cliente && cliente.red ? cliente.red.id : '';
    llenarPlanes();

    form.codigo.readOnly = modo === 'reasignar';
    form.fechaInicio.value = hoy();

    if (modo === 'crear') {
      $('form-titulo').textContent = 'Nuevo cliente';
      $('form-sub').textContent = 'El código sugerido es el siguiente libre; puedes cambiarlo.';
      form.codigo.value = sugerido.codigo;
      $('boton-guardar').textContent = 'Crear cliente';
    } else if (modo === 'editar') {
      $('form-titulo').textContent = 'Editar ' + cliente.codigo;
      $('form-sub').textContent = cliente.cuenta
        ? 'Cambiar el celular no cambia su usuario de acceso.'
        : '';
      llenarDatos(form, cliente);
      $('boton-guardar').textContent = 'Guardar cambios';
    } else {
      $('form-titulo').textContent = 'Reasignar código ' + cliente.codigo;
      $('form-sub').textContent = 'Datos de la persona NUEVA. ' + cliente.nombres
        + ' quedará retirado desde hoy y su historial se conserva.';
      form.codigo.value = cliente.codigo;
      // Se mantiene lo que suele ser del lugar (zona, referencia, plan, IP del equipo)
      form.zona.value = cliente.zona || '';
      form.referencia.value = cliente.referencia || '';
      form.ip.value = cliente.ip || '';
      form.nombreCola.value = cliente.red ? cliente.nombreCola : '';
      if ([...form.planId.options].some((o) => o.value === String(cliente.plan.id))) form.planId.value = cliente.plan.id;
      $('boton-guardar').textContent = 'Reasignar código';
    }
  }

  function llenarDatos(form, cliente) {
    form.codigo.value = cliente.codigo;
    form.nombres.value = cliente.nombres;
    form.celular.value = cliente.celular || '';
    form.zona.value = cliente.zona || '';
    form.referencia.value = cliente.referencia || '';
    form.planId.value = cliente.plan.id;
    form.diaPago.value = cliente.diaPago;
    form.fechaInicio.value = cliente.fechaInicio;
    form.ip.value = cliente.ip || '';
    form.nombreCola.value = cliente.red ? cliente.nombreCola : '';
    form.sinAviso.checked = cliente.sinAviso;
  }

  async function guardarFormulario(evento) {
    evento.preventDefault();
    if (!estadoFormulario) return;
    const { modo, cliente } = estadoFormulario;
    const form = $('form-cliente');
    const cajaErrorFormulario = $('error-formulario');
    limpiarAvisos();
    Sesion.ocultar(cajaErrorFormulario);

    const datos = {
      codigo: form.codigo.value.trim().toUpperCase(),
      nombres: form.nombres.value.trim(),
      celular: form.celular.value.replace(/[\s-]/g, ''),
      zona: form.zona.value.trim(),
      referencia: form.referencia.value.trim(),
      planId: form.planId.value ? Number(form.planId.value) : null,
      diaPago: form.diaPago.value ? Number(form.diaPago.value) : null,
      fechaInicio: form.fechaInicio.value || null,
      ip: form.ip.value.trim(),
      redId: form.redId.value ? Number(form.redId.value) : null,
      nombreCola: form.nombreCola.value.trim(),
      sinAviso: form.sinAviso.checked,
    };

    const problemas = validar(datos);
    if (problemas.length > 0) {
      Sesion.mostrarMensaje(cajaErrorFormulario, 'Revisa los datos:', problemas);
      cajaErrorFormulario.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
      return;
    }

    if (modo === 'reasignar') {
      const confirmado = await confirmar({
        titulo: '¿Reasignar el código ' + cliente.codigo + '?',
        texto: cliente.nombres + ' quedará RETIRADO desde hoy (su historial se conserva) y '
          + datos.nombres + ' será el nuevo cliente ' + cliente.codigo + '. No se puede deshacer.',
        boton: 'Sí, reasignar',
      });
      if (!confirmado) return;
      delete datos.codigo; // el servidor usa el código del cliente que se retira
    }

    const boton = $('boton-guardar');
    const textoBoton = boton.textContent;
    boton.disabled = true;
    boton.textContent = 'Guardando…';
    try {
      let guardado;
      if (modo === 'crear') {
        guardado = await Sesion.api(URL_CLIENTES, { method: 'POST', body: datos });
      } else if (modo === 'editar') {
        guardado = await Sesion.api(URL_CLIENTES + '/' + cliente.id, { method: 'PUT', body: datos });
      } else {
        guardado = await Sesion.api(URL_CLIENTES + '/' + cliente.id + '/reasignar', { method: 'POST', body: datos });
      }
      const mensajes = {
        crear: 'Cliente ' + guardado.codigo + ' creado.',
        editar: 'Cambios guardados.',
        reasignar: 'Código ' + guardado.codigo + ' reasignado a ' + guardado.nombres + '. ' + cliente.nombres + ' quedó retirado.',
      };
      estadoFormulario = null;
      irA('#cliente/' + guardado.id, mensajes[modo]);
    } catch (error) {
      Sesion.mostrarError(cajaErrorFormulario, error);
    } finally {
      boton.disabled = false;
      boton.textContent = textoBoton;
    }
  }

  // Validación rápida en el navegador. El servidor vuelve a validar todo.
  function validar(d) {
    const problemas = [];
    if (estadoFormulario.modo !== 'reasignar' && !FORMATO_CODIGO.test(d.codigo)) {
      problemas.push('El código debe ser el prefijo de la red y letras o números (ej: C-07, CP-10 o CP-W2).');
    }
    if (!d.nombres) problemas.push('El nombre es obligatorio.');
    if (d.celular && !FORMATO_CELULAR.test(d.celular)) {
      problemas.push('El celular debe tener 9 dígitos y empezar con 9 (ej: 987654321).');
    }
    if (!d.planId) problemas.push('Elige un plan.');
    if (!Number.isInteger(d.diaPago) || d.diaPago < 1 || d.diaPago > 28) {
      problemas.push('El día de pago debe estar entre 1 y 28.');
    }
    if (!d.fechaInicio) problemas.push('La fecha de inicio es obligatoria.');
    if (d.ip && !FORMATO_IPV4.test(d.ip)) problemas.push('La IP no es una IPv4 válida (ej: 192.168.1.20).');

    if (d.redId && d.nombreCola && !FORMATO_NOMBRE_COLA.test(d.nombreCola)) {
      problemas.push('El nombre de la cola solo puede tener letras, números, punto, guion y guion bajo (sin espacios).');
    }
    return problemas;
  }

  // =====================================================================
  // Utilidades
  // =====================================================================

  // Ventana de confirmación con <dialog>. Devuelve true si se pulsó el botón de confirmar.
  function confirmar({ titulo, texto, boton }) {
    const dialogo = $('dialogo');
    $('dialogo-titulo').textContent = titulo;
    $('dialogo-texto').textContent = texto;
    $('dialogo-si').textContent = boton;
    dialogo.returnValue = '';
    return new Promise((resolver) => {
      dialogo.addEventListener('close', () => resolver(dialogo.returnValue === 'si'), { once: true });
      dialogo.showModal();
    });
  }

  function crearSpan(clase, texto) {
    const span = document.createElement('span');
    span.className = clase;
    span.textContent = texto;
    return span;
  }

  function crearEstado(estado) {
    return crearSpan('estado estado-' + estado.toLowerCase(), ETIQUETA_ESTADO[estado]);
  }

  function crearDato(etiqueta, valor) {
    const fila = document.createElement('div');
    const dt = document.createElement('dt');
    dt.textContent = etiqueta;
    const dd = document.createElement('dd');
    dd.textContent = valor || '—';
    fila.append(dt, dd);
    return fila;
  }

  // "2026-07-01" -> "01/07/2026"
  function formatearFecha(iso) {
    if (!iso) return '';
    const [anio, mes, dia] = iso.split('-');
    return dia + '/' + mes + '/' + anio;
  }

  // Fecha de hoy en la hora local (toISOString usaría la hora UTC y podría dar mañana)
  function hoy() {
    const d = new Date();
    return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0') + '-' + String(d.getDate()).padStart(2, '0');
  }

  function limpiarAvisos() {
    Sesion.ocultar(cajaExito);
    Sesion.ocultar(cajaError);
  }
})();
