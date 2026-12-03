// Barra de navegación del ADMIN. Se agrega dentro de la barra superior de cada página:
// en celular queda fija abajo de la pantalla (como una app) y en escritorio arriba, junto al nombre.
// Se carga después de iconos.js.

(() => {
  // operador: true = también la ve el OPERADOR (las demás son solo del ADMIN)
  const SECCIONES = [
    { ruta: '/admin/inicio.html', texto: 'Inicio', icono: 'inicio', operador: true },
    { ruta: '/admin/clientes.html', texto: 'Clientes', icono: 'clientes', operador: true },
    { ruta: '/admin/pagos.html', texto: 'Pagos', icono: 'pagos', operador: true },
    { ruta: '/admin/caja.html', texto: 'Caja', icono: 'dinero', operador: true },
    { ruta: '/admin/estadisticas.html', texto: 'Estadísticas', icono: 'calendario' },
    { ruta: '/admin/planes.html', texto: 'Planes', icono: 'planes' },
    { ruta: '/admin/redes.html', texto: 'Redes', icono: 'router' },
    { ruta: '/admin/administradores.html', texto: 'Admins', icono: 'escudo' },
    { ruta: '/admin/configuracion.html', texto: 'Configuración', icono: 'configuracion' },
  ];

  const barra = document.querySelector('header.barra');
  const sesion = Sesion.obtener();
  if (!barra || !sesion) return;
  const esAdmin = sesion.datos.rol === 'ADMIN';

  const visibles = SECCIONES.filter((seccion) => esAdmin || seccion.operador);

  const nav = document.createElement('nav');
  nav.className = 'nav-admin';
  nav.setAttribute('aria-label', 'Menú principal');
  const lista = document.createElement('ul');
  let activo = null;

  visibles.forEach((seccion) => {
    const item = document.createElement('li');
    const enlace = document.createElement('a');
    enlace.href = seccion.ruta;
    enlace.className = 'nav-enlace';
    if (location.pathname === seccion.ruta) {
      enlace.setAttribute('aria-current', 'page'); // la página actual se resalta
      activo = item;
    }
    const texto = document.createElement('span');
    texto.textContent = seccion.texto;
    enlace.append(Iconos.crear(seccion.icono), texto);
    item.appendChild(enlace);
    lista.appendChild(item);
  });

  nav.appendChild(lista);
  // Entre el nombre de la empresa y el botón de salir
  barra.insertBefore(nav, barra.querySelector('#cerrar-sesion'));
  document.body.classList.add('con-nav-admin');

  // En celular, si hay más de 4 opciones (ADMIN) la barra se desliza de lado; el OPERADOR tiene 4 fijas
  if (visibles.length > 4) {
    nav.classList.add('nav-deslizable');

    // El degradado de la derecha se quita al llegar al final
    const marcarFinal = () => {
      nav.classList.toggle('al-final', lista.scrollLeft + lista.clientWidth >= lista.scrollWidth - 2);
    };
    lista.addEventListener('scroll', marcarFinal, { passive: true });
    window.addEventListener('resize', marcarFinal);

    // La opción de la página actual se desplaza sola hasta quedar a la vista (centrada si se puede)
    if (activo) {
      const caja = lista.getBoundingClientRect();
      const item = activo.getBoundingClientRect();
      lista.scrollLeft += item.left - caja.left - (caja.width - item.width) / 2;
    }
    marcarFinal();
  }
})();
