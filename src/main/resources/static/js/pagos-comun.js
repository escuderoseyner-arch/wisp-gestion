// Código de pagos que comparten admin/pagos.html, admin/clientes.html y el panel:
// la ventana "Registrar pago" (un abono), la ventana "Ajuste o descuento" (solo ADMIN)
// y funciones para mostrar meses, montos y estados.
// Se carga después de sesion.js y formato.js.

const Pagos = (() => {
  const URL_PAGOS = '/api/admin/pagos';

  const METODOS = { YAPE: 'Yape', PLIN: 'Plin', TRANSFERENCIA: 'Transferencia', EFECTIVO: 'Efectivo', OTRO: 'Otro' };
  const ESTADOS_MES = { PAGADO: 'Pagado', PENDIENTE: 'Pendiente', VENCIDO: 'Vencido', NO_APLICA: 'No aplica' };

  // Formatos: vienen de formato.js
  const { dinero, nombreMes, fecha, hoy, mesActual } = Formato;

  function crearEstadoMes(estado) {
    const span = document.createElement('span');
    span.className = 'estado estado-' + estado.toLowerCase();
    span.textContent = ESTADOS_MES[estado];
    return span;
  }

  // Botón "Recordar": enlace wa.me al celular del cliente con la plantilla de la empresa.
  //   {nombre} = nombre del cliente, {monto} = lo que falta pagar, {mes} = meses en español.
  // Devuelve null si el cliente no tiene celular o no hay meses que recordar.
  function crearBotonRecordar({ plantilla, codigoPais, moneda, celular, nombre, periodos, monto }) {
    if (!celular || !plantilla || periodos.length === 0) return null;
    const texto = Formato.rellenarPlantilla(plantilla, {
      nombre,
      monto: dinero(moneda, monto),
      mes: Formato.mesesEnTexto(periodos),
    });
    const url = Formato.enlaceWhatsApp(codigoPais, celular, texto);
    if (!url) return null;

    const enlace = document.createElement('a');
    enlace.className = 'boton boton-whatsapp boton-compacto';
    enlace.href = url;
    enlace.target = '_blank';
    enlace.rel = 'noopener noreferrer';
    enlace.textContent = 'Recordar';
    Iconos.en(enlace, 'whatsapp');
    enlace.setAttribute('aria-label', 'Enviar recordatorio por WhatsApp a ' + nombre);
    return enlace;
  }

  // Texto corto del vencimiento de un mes con algo pendiente
  function textoVence(mes) {
    if (mes.estado === 'VENCIDO') return 'Venció el ' + fecha(mes.vence);
    if (mes.periodo > mesActual()) return 'Adelantado · vence el ' + fecha(mes.vence);
    return 'Vence el ' + fecha(mes.vence);
  }

  // "Cargo S/ 79.00 · abonado S/ 21.00 · falta S/ 58.00" (lo justo según el caso)
  function textoCargo(moneda, { cargo, abonado, pendiente }) {
    const partes = ['Cargo ' + dinero(moneda, cargo)];
    if (Number(abonado) > 0 && Number(pendiente) > 0) partes.push('abonado ' + dinero(moneda, abonado));
    if (Number(pendiente) > 0) partes.push('falta ' + dinero(moneda, pendiente));
    return partes.join(' · ');
  }

  // ---------- Ventana "Registrar pago" ----------

  // HTML fijo, sin ningún dato del usuario: por eso es seguro usar innerHTML aquí.
  // Los datos (nombres, montos) se ponen después con textContent.
  const PLANTILLA = `
    <form id="pago-form" novalidate>
      <h2 id="pago-titulo" class="panel-titulo">Registrar pago</h2>
      <p id="pago-cliente" class="saludo-sub"></p>
      <p id="pago-situacion" class="pagos-resumen"></p>
      <div id="pago-error" class="aviso aviso-error" role="alert" hidden></div>

      <div class="fila-campos">
        <div class="campo">
          <label for="pago-monto">Monto que entrega</label>
          <input id="pago-monto" type="number" inputmode="decimal" min="0.01" step="0.01" required>
        </div>
        <div class="campo">
          <label for="pago-fecha">Fecha de pago</label>
          <input id="pago-fecha" type="date" required>
        </div>
      </div>

      <p id="pago-reparto" class="total-pago" aria-live="polite">Escribe el monto para ver a qué meses se aplica.</p>

      <div class="campo">
        <label for="pago-metodo">Método</label>
        <select id="pago-metodo" required></select>
      </div>

      <div class="campo">
        <label for="pago-observacion">Observación <span class="opcional">(opcional)</span></label>
        <input id="pago-observacion" type="text" maxlength="255" autocomplete="off"
               placeholder="Ej: pagó en la tienda">
      </div>

      <div class="acciones">
        <button type="submit" id="pago-guardar" class="boton boton-primario">Registrar pago</button>
        <button type="button" id="pago-cancelar" class="boton boton-secundario">Cancelar</button>
      </div>
    </form>`;

  let dialogo = null;
  let estadoCuenta = null;
  let guardado = false;
  let simulacion = null;       // { monto, texto } del reparto que se está mostrando
  let numeroSimulacion = 0;    // evita que una respuesta lenta pise a una más nueva
  let esperaSimulacion = null;
  const $ = (id) => document.getElementById(id);

  function crearDialogo() {
    dialogo = document.createElement('dialog');
    dialogo.className = 'dialogo dialogo-pago';
    dialogo.setAttribute('aria-labelledby', 'pago-titulo');
    dialogo.innerHTML = PLANTILLA;
    document.body.appendChild(dialogo);

    $('pago-metodo').replaceChildren(new Option('Elige el método', ''),
      ...Object.entries(METODOS).map(([valor, texto]) => new Option(texto, valor)));

    $('pago-form').addEventListener('submit', registrar);
    $('pago-cancelar').addEventListener('click', () => dialogo.close());
    $('pago-monto').addEventListener('input', () => {
      clearTimeout(esperaSimulacion);
      esperaSimulacion = setTimeout(simular, 300);
    });
  }

  // Abre la ventana para un cliente. Devuelve una promesa: true si se registró el pago, false si se canceló.
  // Si el estado de cuenta no se puede cargar, la promesa falla con el error.
  async function abrirFormulario(clienteId) {
    if (!dialogo) crearDialogo();
    estadoCuenta = await Sesion.api(URL_PAGOS + '/cliente/' + clienteId);

    const c = estadoCuenta.cliente;
    const moneda = estadoCuenta.moneda;
    $('pago-cliente').textContent = c.codigo + ' · ' + c.nombres + ' · ' + c.planNombre;
    const situacion = $('pago-situacion');
    if (Number(estadoCuenta.totalPendiente) > 0) {
      situacion.textContent = 'Debe ' + dinero(moneda, estadoCuenta.totalPendiente) + '.';
    } else if (Number(estadoCuenta.saldoAFavor) > 0) {
      situacion.textContent = 'Está al día y tiene ' + dinero(moneda, estadoCuenta.saldoAFavor) + ' a favor.';
    } else {
      situacion.textContent = 'Está al día. Lo que pague quedará a favor para sus próximos meses.';
    }
    situacion.classList.toggle('con-deuda', Number(estadoCuenta.deudaVencida) > 0);
    Sesion.ocultar($('pago-error'));

    $('pago-monto').value = '';
    $('pago-fecha').value = hoy();
    $('pago-fecha').max = hoy();
    $('pago-metodo').value = '';
    $('pago-observacion').value = '';
    $('pago-guardar').disabled = false;
    simulacion = null;
    $('pago-reparto').textContent = 'Escribe el monto para ver a qué meses se aplica.';

    guardado = false;
    dialogo.showModal();
    $('pago-monto').focus();
    return new Promise((resolver) => {
      dialogo.addEventListener('close', () => resolver(guardado), { once: true });
    });
  }

  // Pide al servidor cómo se repartiría el monto escrito (no guarda nada)
  async function simular() {
    const monto = Number($('pago-monto').value);
    const miNumero = ++numeroSimulacion;
    simulacion = null;
    if (!(monto > 0)) {
      $('pago-reparto').textContent = 'Escribe el monto para ver a qué meses se aplica.';
      return null;
    }
    $('pago-reparto').textContent = 'Calculando…';
    try {
      const respuesta = await Sesion.api(URL_PAGOS + '/simular', {
        method: 'POST',
        body: { clienteId: estadoCuenta.cliente.id, monto },
      });
      if (miNumero !== numeroSimulacion) return null;
      simulacion = { monto, texto: respuesta.texto };
      $('pago-reparto').textContent = respuesta.texto;
      return simulacion;
    } catch (error) {
      if (miNumero === numeroSimulacion) $('pago-reparto').textContent = error.message;
      return null;
    }
  }

  async function registrar(evento) {
    evento.preventDefault();
    const cajaError = $('pago-error');
    Sesion.ocultar(cajaError);

    const datos = {
      clienteId: estadoCuenta.cliente.id,
      monto: Number($('pago-monto').value),
      fechaPago: $('pago-fecha').value || null,
      metodo: $('pago-metodo').value || null,
      observacion: $('pago-observacion').value.trim(),
    };

    // Validación rápida en el navegador. El servidor vuelve a validar todo.
    const problemas = [];
    if (!(datos.monto > 0)) problemas.push('El monto debe ser mayor que 0.');
    if (!datos.fechaPago) problemas.push('La fecha de pago es obligatoria.');
    else if (datos.fechaPago > hoy()) problemas.push('La fecha de pago no puede ser futura.');
    if (!datos.metodo) problemas.push('Elige el método de pago.');
    if (problemas.length > 0) {
      Sesion.mostrarMensaje(cajaError, 'Revisa los datos:', problemas);
      return;
    }

    // Siempre se ve cómo se reparte ANTES de guardar: si aún no se mostró para este monto, se muestra y se espera
    if (!simulacion || simulacion.monto !== datos.monto) {
      clearTimeout(esperaSimulacion);
      await simular();
      return;
    }

    const boton = $('pago-guardar');
    boton.disabled = true;
    boton.textContent = 'Guardando…';
    try {
      await Sesion.api(URL_PAGOS, { method: 'POST', body: datos });
      guardado = true;
      dialogo.close();
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    } finally {
      boton.disabled = false;
      boton.textContent = 'Registrar pago';
    }
  }

  // ---------- Ventana "Ajuste o descuento" (solo ADMIN) ----------

  const PLANTILLA_AJUSTE = `
    <form id="ajuste-form" novalidate>
      <h2 id="ajuste-titulo" class="panel-titulo">Ajuste o descuento</h2>
      <p id="ajuste-mes" class="saludo-sub"></p>
      <div id="ajuste-error" class="aviso aviso-error" role="alert" hidden></div>

      <div class="fila-campos">
        <div class="campo">
          <label for="ajuste-tipo">Tipo</label>
          <select id="ajuste-tipo">
            <option value="-1">Descuento (baja el cargo)</option>
            <option value="1">Recargo (sube el cargo)</option>
          </select>
        </div>
        <div class="campo">
          <label for="ajuste-monto">Monto</label>
          <input id="ajuste-monto" type="number" inputmode="decimal" min="0.01" step="0.01" required>
        </div>
      </div>

      <div class="campo">
        <label for="ajuste-motivo">Motivo</label>
        <input id="ajuste-motivo" type="text" maxlength="255" autocomplete="off" required
               placeholder="Ej: compensación por 5 días sin servicio">
      </div>

      <div class="acciones">
        <button type="submit" id="ajuste-guardar" class="boton boton-primario">Guardar ajuste</button>
        <button type="button" id="ajuste-cancelar" class="boton boton-secundario">Cancelar</button>
      </div>
    </form>`;

  let dialogoAjuste = null;
  let mesAjuste = null;
  let ajustado = false;

  function crearDialogoAjuste() {
    dialogoAjuste = document.createElement('dialog');
    dialogoAjuste.className = 'dialogo dialogo-pago';
    dialogoAjuste.setAttribute('aria-labelledby', 'ajuste-titulo');
    dialogoAjuste.innerHTML = PLANTILLA_AJUSTE;
    document.body.appendChild(dialogoAjuste);
    $('ajuste-form').addEventListener('submit', guardarAjuste);
    $('ajuste-cancelar').addEventListener('click', () => dialogoAjuste.close());
  }

  // mes: un elemento de "meses" del estado de cuenta. Devuelve una promesa: true si se guardó.
  function abrirAjuste(mes, moneda) {
    if (!dialogoAjuste) crearDialogoAjuste();
    mesAjuste = mes;
    $('ajuste-mes').textContent = nombreMes(mes.periodo) + ' · ' + textoCargo(moneda, mes);
    $('ajuste-tipo').value = '-1';
    $('ajuste-monto').value = '';
    $('ajuste-motivo').value = '';
    Sesion.ocultar($('ajuste-error'));
    ajustado = false;
    dialogoAjuste.showModal();
    return new Promise((resolver) => {
      dialogoAjuste.addEventListener('close', () => resolver(ajustado), { once: true });
    });
  }

  async function guardarAjuste(evento) {
    evento.preventDefault();
    const cajaError = $('ajuste-error');
    Sesion.ocultar(cajaError);
    const monto = Number($('ajuste-monto').value);
    const motivo = $('ajuste-motivo').value.trim();
    const problemas = [];
    if (!(monto > 0)) problemas.push('El monto debe ser mayor que 0.');
    if (!motivo) problemas.push('Escribe el motivo.');
    if (problemas.length > 0) {
      Sesion.mostrarMensaje(cajaError, 'Revisa los datos:', problemas);
      return;
    }

    const boton = $('ajuste-guardar');
    boton.disabled = true;
    try {
      await Sesion.api(URL_PAGOS + '/cargos/' + mesAjuste.cargoId + '/ajustes', {
        method: 'POST',
        body: { monto: monto * Number($('ajuste-tipo').value), motivo },
      });
      ajustado = true;
      dialogoAjuste.close();
    } catch (error) {
      Sesion.mostrarError(cajaError, error);
    } finally {
      boton.disabled = false;
    }
  }

  return {
    URL_PAGOS,
    METODOS,
    abrirFormulario,
    abrirAjuste,
    dinero,
    nombreMes,
    fecha,
    mesActual,
    crearEstadoMes,
    crearBotonRecordar,
    textoVence,
    textoCargo,
  };
})();
