// Tablero de estadísticas de cobranza (solo ADMIN): cobranza del mes, pagos por día, deudores,
// al día y atrasados, clientes que pagan tarde, planes y tendencia de 6 meses. Filtrable por mes y red.
// Las gráficas usan Chart.js (cargado en el HTML). Si no carga, el resto del tablero sigue funcionando.

(() => {
  const datosSesion = Sesion.requerir({ rol: document.body.dataset.rol });
  if (!datosSesion) return; // ya se está redirigiendo

  const URL_ESTADISTICAS = '/api/admin/estadisticas';
  const MESES_CORTOS = ['ene', 'feb', 'mar', 'abr', 'may', 'jun', 'jul', 'ago', 'sep', 'oct', 'nov', 'dic'];

  const $ = (id) => document.getElementById(id);
  const cajaError = $('error');
  // Evita que una respuesta lenta pise a una más nueva (al cambiar mes o red seguido)
  let numeroDeCarga = 0;
  // Último dato recibido: al cambiar de tema se vuelven a dibujar las gráficas con los colores nuevos
  let ultimoDato = null;
  const graficas = {};

  Sesion.cargarEmpresa();
  $('cerrar-sesion').addEventListener('click', Sesion.cerrar);
  $('mes').value = Formato.mesActual();
  $('mes').addEventListener('change', cargar);
  // Primero el selector de red (recuerda la última elegida), después la carga inicial
  SelectorRed.iniciar($('selector-red'), cargar).finally(cargar);
  // Las gráficas usan los colores del tema: si se cambia claro/oscuro, se vuelven a pintar
  new MutationObserver(() => { if (ultimoDato) dibujarGraficas(ultimoDato); })
    .observe(document.documentElement, { attributes: true, attributeFilter: ['data-tema'] });

  async function cargar() {
    const mes = $('mes').value;
    if (!mes) return;
    Sesion.ocultar(cajaError);
    const carga = ++numeroDeCarga;
    $('cargando').hidden = false;
    try {
      const url = SelectorRed.enUrl(URL_ESTADISTICAS + '?mes=' + encodeURIComponent(mes));
      const datos = await Sesion.api(url);
      if (carga !== numeroDeCarga) return;
      dibujar(datos);
    } catch (error) {
      if (carga === numeroDeCarga) Sesion.mostrarError(cajaError, error);
    } finally {
      if (carga === numeroDeCarga) $('cargando').hidden = true;
    }
  }

  function dibujar(datos) {
    ultimoDato = datos;
    const m = datos.moneda;
    $('titulo-mes').textContent = 'Resumen de ' + Formato.nombreMes(datos.periodo);
    $('tablero').hidden = false;
    dibujarAyudaTodas(datos);

    dibujarCobranza(datos.total, m);
    dibujarDeudores(datos.topDeudores, m);
    dibujarIrregulares(datos.irregulares);
    dibujarClientes(datos.total);

    $('bloque-redes').hidden = datos.redes.length <= 1;
    $('lista-redes').replaceChildren(...datos.redes.map((red) => {
      const item = document.createElement('li');
      item.className = 'fila';
      const titulo = document.createElement('strong');
      titulo.textContent = red.redNombre;
      const detalle = document.createElement('small');
      detalle.textContent = resumenRed(red.indicadores, m);
      item.append(titulo, detalle);
      return item;
    }));

    dibujarGraficas(datos);
  }

  // ---------- Textos y cifras ----------

  // Aclara qué suma "Todas las redes": solo las marcadas como caja combinada (Redes > Editar).
  // Cuypirmarca no entra; se ve eligiéndola sola en el selector.
  function dibujarAyudaTodas(datos) {
    const enTodas = SelectorRed.redId() === null;
    const ayuda = $('ayuda-todas');
    ayuda.hidden = $('selector-red').hidden || !enTodas;
    ayuda.textContent = datos.redesTodas
      ? 'Todas las redes suma solo ' + datos.redesTodas + '. Las demás redes se ven eligiéndolas en la lista.'
      : 'Ninguna red está marcada para juntarse, así que "Todas las redes" suma todas. Márcalas en Redes > Editar.';
  }

  function dibujarCobranza(ind, moneda) {
    $('esperado').textContent = Formato.dinero(moneda, Number(ind.esperado));
    $('cobrado').textContent = Formato.dinero(moneda, Number(ind.cobrado));
    $('pendiente').textContent = Formato.dinero(moneda, Number(ind.pendiente));

    const hayCargos = ind.porcentajeCobranza != null;
    const porcentaje = hayCargos ? Number(ind.porcentajeCobranza) : 0;
    $('porcentaje').textContent = hayCargos ? porcentaje + ' %' : 'Sin cargos este mes';
    $('progreso-barra').style.width = Math.min(100, Math.max(0, porcentaje)) + '%';
    $('progreso').setAttribute('aria-valuenow', String(porcentaje));
  }

  function dibujarClientes(ind) {
    $('resumen-clientes').textContent = ind.clientesAlDia + ' al día · ' + ind.clientesAtrasados + ' atrasados';
  }

  function dibujarDeudores(deudores, moneda) {
    $('lista-deudores').replaceChildren(...deudores.map((c) => {
      const item = document.createElement('li');
      item.className = 'fila';
      const texto = document.createElement('div');
      texto.className = 'fila-texto';
      const nombre = document.createElement('strong');
      nombre.textContent = c.codigo + ' · ' + c.nombres;
      texto.appendChild(nombre);
      const monto = document.createElement('span');
      monto.className = 'fila-monto monto-deuda';
      monto.textContent = Formato.dinero(moneda, Number(c.deuda));
      item.append(texto, monto);
      return item;
    }));
    $('sin-deudores').hidden = deudores.length > 0;
  }

  function dibujarIrregulares(lista) {
    $('lista-irregulares').replaceChildren(...lista.map((c) => {
      const item = document.createElement('li');
      item.className = 'fila';
      const texto = document.createElement('div');
      texto.className = 'fila-texto';
      const nombre = document.createElement('strong');
      nombre.textContent = c.codigo + ' · ' + c.nombres;
      const detalle = document.createElement('small');
      detalle.textContent = 'Pagó tarde ' + c.mesesPagadosTarde + ' de los últimos 6 meses';
      texto.append(nombre, detalle);
      item.appendChild(texto);
      return item;
    }));
    $('sin-irregulares').hidden = lista.length > 0;
  }

  function resumenRed(ind, moneda) {
    const porcentaje = ind.porcentajeCobranza == null ? 'sin cargos' : ind.porcentajeCobranza + ' % cobrado';
    return Formato.dinero(moneda, Number(ind.cobrado)) + ' de ' + Formato.dinero(moneda, Number(ind.esperado))
      + ' · ' + porcentaje + ' · ' + ind.clientesAlDia + ' al día, ' + ind.clientesAtrasados + ' atrasados';
  }

  // ---------- Gráficas ----------

  // Colores del tema actual (claro u oscuro), leídos de las variables CSS
  function colores() {
    const estilo = getComputedStyle(document.documentElement);
    const variable = (nombre) => estilo.getPropertyValue(nombre).trim();
    return {
      texto: variable('--texto-suave'),
      rejilla: variable('--borde'),
      primario: variable('--primario'),
      ok: variable('--ok-texto'),
      alerta: variable('--alerta-texto'),
      error: variable('--error-texto'),
    };
  }

  function dibujarGraficas(datos) {
    if (typeof Chart === 'undefined') {
      Sesion.mostrarMensaje(cajaError, 'No se pudieron cargar las gráficas. Revisa la conexión a internet y recarga la página.');
      return;
    }
    const c = colores();
    const moneda = datos.moneda;
    const ejes = (opciones = {}) => ({
      x: { ticks: { color: c.texto }, grid: { color: c.rejilla }, ...opciones.x },
      y: { ticks: { color: c.texto }, grid: { color: c.rejilla }, beginAtZero: true, ...opciones.y },
    });
    const leyenda = { labels: { color: c.texto } };

    pintarGrafica('grafica-dias', {
      type: 'bar',
      data: {
        labels: datos.cobradoPorDia.map((d) => String(d.dia)),
        datasets: [{
          label: 'Recaudado',
          data: datos.cobradoPorDia.map((d) => Number(d.monto)),
          backgroundColor: c.primario,
          borderRadius: 4,
        }],
      },
      options: {
        responsive: true, maintainAspectRatio: false,
        plugins: {
          legend: { display: false },
          tooltip: { callbacks: { label: (ctx) => Formato.dinero(moneda, ctx.parsed.y) } },
        },
        scales: ejes({ x: { title: { display: true, text: 'Día del mes', color: c.texto } } }),
      },
    });

    pintarGrafica('grafica-clientes', {
      type: 'doughnut',
      data: {
        labels: ['Al día', 'Atrasados'],
        datasets: [{
          data: [datos.total.clientesAlDia, datos.total.clientesAtrasados],
          backgroundColor: [c.ok, c.error],
          borderWidth: 0,
        }],
      },
      options: {
        responsive: true, maintainAspectRatio: false, cutout: '62%',
        plugins: { legend: { position: 'bottom', labels: { color: c.texto } } },
      },
    });

    pintarGrafica('grafica-planes', {
      type: 'bar',
      data: {
        labels: datos.clientesPorPlan.map((p) => p.plan),
        datasets: [{
          label: 'Clientes',
          data: datos.clientesPorPlan.map((p) => p.clientes),
          backgroundColor: c.primario,
          borderRadius: 4,
        }],
      },
      options: {
        indexAxis: 'y', responsive: true, maintainAspectRatio: false,
        plugins: { legend: { display: false } },
        scales: ejes({ x: { ticks: { color: c.texto, precision: 0 } } }),
      },
    });
    $('sin-planes').hidden = datos.clientesPorPlan.length > 0;

    pintarGrafica('grafica-tendencia', {
      type: 'line',
      data: {
        labels: datos.tendencia.map((t) => etiquetaMes(t.periodo)),
        datasets: [{
          label: '% cobrado',
          data: datos.tendencia.map((t) => (t.porcentajeCobranza == null ? null : Number(t.porcentajeCobranza))),
          borderColor: c.primario,
          backgroundColor: c.primario,
          tension: 0.3,
          spanGaps: false,
          pointRadius: 4,
        }],
      },
      options: {
        responsive: true, maintainAspectRatio: false,
        plugins: {
          legend: { display: false },
          tooltip: { callbacks: { label: (ctx) => ctx.parsed.y + ' % cobrado' } },
        },
        scales: ejes({ y: { min: 0, max: 100, ticks: { color: c.texto, callback: (v) => v + ' %' } } }),
      },
    });
  }

  // Crea la gráfica (destruye la anterior si existe). OJO: no llamarla "dibujar": ese nombre es
  // el del tablero (dibujar(datos)) y la segunda declaración lo pisaba en silencio.
  function pintarGrafica(id, config) {
    const lienzo = $(id);
    if (!lienzo) return;
    if (graficas[id]) {
      graficas[id].destroy();
    }
    graficas[id] = new Chart(lienzo, config);
  }

  // "2026-10" -> "oct 26"
  function etiquetaMes(periodo) {
    const [anio, mes] = periodo.split('-').map(Number);
    return MESES_CORTOS[mes - 1] + ' ' + String(anio).slice(2);
  }
})();
