// Panel de estadísticas de cobranza (solo ADMIN): totales del mes, al día vs atrasados,
// cliente con más deuda y el desglose por red. Filtrable por mes y por red.

(() => {
  const datosSesion = Sesion.requerir({ rol: document.body.dataset.rol });
  if (!datosSesion) return; // ya se está redirigiendo

  const URL_ESTADISTICAS = '/api/admin/estadisticas';

  const $ = (id) => document.getElementById(id);
  const cajaError = $('error');
  // Evita que una respuesta lenta pise a una más nueva (al cambiar mes o red seguido)
  let numeroDeCarga = 0;

  Sesion.cargarEmpresa();
  $('cerrar-sesion').addEventListener('click', Sesion.cerrar);
  $('mes').value = Formato.mesActual();
  $('mes').addEventListener('change', cargar);
  // Primero el selector de red (recuerda la última elegida), después la carga inicial
  SelectorRed.iniciar($('selector-red'), cargar).finally(cargar);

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
    $('titulo-mes').textContent = 'Resumen de ' + Formato.nombreMes(datos.periodo);
    dibujarTotal(datos.total, datos.moneda);

    $('bloque-cobranza').hidden = false;
    $('bloque-clientes').hidden = false;
    $('bloque-redes').hidden = datos.redes.length <= 1;
    $('lista-redes').replaceChildren(...datos.redes.map((red) => {
      const item = document.createElement('li');
      item.className = 'fila';
      const titulo = document.createElement('strong');
      titulo.textContent = red.redNombre;
      const detalle = document.createElement('small');
      detalle.textContent = resumen(red.indicadores, datos.moneda);
      item.append(titulo, detalle);
      return item;
    }));
  }

  function dibujarTotal(ind, moneda) {
    $('esperado').textContent = Formato.dinero(moneda, Number(ind.esperado));
    $('cobrado').textContent = Formato.dinero(moneda, Number(ind.cobrado));
    $('pendiente').textContent = Formato.dinero(moneda, Number(ind.pendiente));
    $('porcentaje').textContent = ind.porcentajeCobranza == null ? 'Sin cargos este mes'
      : ind.porcentajeCobranza + ' %';

    $('al-dia').textContent = ind.clientesAlDia;
    $('atrasados').textContent = ind.clientesAtrasados;
    const mayor = ind.clienteMayorDeuda;
    $('mayor-deuda').textContent = mayor
      ? mayor.codigo + ' · ' + mayor.nombres + ' · debe ' + Formato.dinero(moneda, Number(mayor.deuda))
      : 'Nadie está atrasado';
  }

  // Una línea por red: cobranza, al día y atrasados
  function resumen(ind, moneda) {
    const porcentaje = ind.porcentajeCobranza == null ? 'sin cargos' : ind.porcentajeCobranza + ' % cobrado';
    return Formato.dinero(moneda, Number(ind.cobrado)) + ' de ' + Formato.dinero(moneda, Number(ind.esperado))
      + ' · ' + porcentaje + ' · ' + ind.clientesAlDia + ' al día, ' + ind.clientesAtrasados + ' atrasados';
  }
})();
