package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.ClienteDetalleResponse;
import com.escuderoseyner.wisp.dto.ClienteRequest;
import com.escuderoseyner.wisp.dto.ClienteResumenResponse;
import com.escuderoseyner.wisp.dto.DatosCliente;
import com.escuderoseyner.wisp.dto.MigrarClienteRequest;
import com.escuderoseyner.wisp.dto.ReasignarCodigoRequest;
import com.escuderoseyner.wisp.dto.SiguienteCodigoResponse;
import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.EstadoCliente;
import com.escuderoseyner.wisp.model.MotivoAccion;
import com.escuderoseyner.wisp.model.Plan;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Un cliente nunca se borra. Al retirarse queda RETIRADO con todo su historial,
// y su código puede pasar a otra persona (reasignar), que es un registro nuevo.
@Service
public class ClienteService {

    // Prefijo de la red (C-, CP-, ...) y luego letras y números. Ej: C-07, CP-10, CP-W2 (sin antena)
    private static final Pattern FORMATO_CODIGO = Pattern.compile("^([A-Z]{1,4}-)([A-Z0-9]{1,8})$");
    // Solo los códigos numéricos (C-07, CP-10): con ellos se calcula el "siguiente código" y el orden
    private static final Pattern CODIGO_NUMERICO = Pattern.compile("^([A-Z]{1,4}-)(\\d{1,8})$");
    private static final String PREFIJO_SIN_RED = "C-";
    private static final Pattern FORMATO_CELULAR = Pattern.compile("^9\\d{8}$");
    // Cuatro números de 0 a 255 separados por puntos, sin ceros a la izquierda
    private static final Pattern FORMATO_IPV4 = Pattern.compile(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$");

    // Nombre de cola en el MikroTik: sin espacios ni caracteres que rompan los scripts de RouterOS
    private static final Pattern FORMATO_NOMBRE_COLA = Pattern.compile("^[A-Za-z0-9][A-Za-z0-9._-]{0,39}$");

    public static final List<EstadoCliente> VIGENTES = List.of(EstadoCliente.ACTIVO, EstadoCliente.SUSPENDIDO);
    private static final int MAX_LARGO_BUSQUEDA = 100;

    // Por prefijo y luego número: C-2, C-10, C-100, CP-01 (como texto, C-100 iría antes que C-2).
    // Público porque PagoService ordena igual la lista del mes.
    public static final Comparator<Cliente> POR_CODIGO =
            Comparator.comparing((Cliente c) -> prefijoDeCodigo(c.getCodigo()))
                    .thenComparingLong(c -> numeroDeCodigo(c.getCodigo()))
                    .thenComparing(Cliente::getCodigo)
                    .thenComparing(Cliente::getId);

    private final ClienteRepository clienteRepository;
    private final UsuarioRepository usuarioRepository;
    private final PlanService planService;
    private final RedRepository redRepository;
    private final SincronizacionService sincronizacionService;
    private final CargoService cargoService;
    private final AlcanceRedes alcanceRedes;

    public ClienteService(ClienteRepository clienteRepository, UsuarioRepository usuarioRepository,
                          PlanService planService, RedRepository redRepository,
                          SincronizacionService sincronizacionService, CargoService cargoService,
                          AlcanceRedes alcanceRedes) {
        this.clienteRepository = clienteRepository;
        this.usuarioRepository = usuarioRepository;
        this.planService = planService;
        this.redRepository = redRepository;
        this.sincronizacionService = sincronizacionService;
        this.cargoService = cargoService;
        this.alcanceRedes = alcanceRedes;
    }

    // ---------- Consultas ----------

    // Sin estado: solo vigentes (ACTIVO y SUSPENDIDO). redId null = todas las redes que puede ver.
    @Transactional(readOnly = true)
    public List<ClienteResumenResponse> listar(EstadoCliente estado, String zona, String busqueda, Integer redId) {
        Alcance.FiltroRed filtro = alcanceRedes.actual().filtro(redId);
        List<EstadoCliente> estados = estado != null ? List.of(estado) : VIGENTES;

        String patron = null;
        String texto = limpiarTexto(busqueda);
        if (texto != null) {
            if (texto.length() > MAX_LARGO_BUSQUEDA) {
                texto = texto.substring(0, MAX_LARGO_BUSQUEDA);
            }
            patron = "%" + escaparLike(texto.toLowerCase(Locale.ROOT)) + "%";
        }

        return clienteRepository.buscar(estados, limpiarTexto(zona), patron).stream()
                .filter(filtro::incluye)
                .sorted(POR_CODIGO)
                .map(this::aResumen)
                .toList();
    }

    // Zonas de los clientes que puede ver (un operador no ve las zonas de otras redes)
    @Transactional(readOnly = true)
    public List<String> zonas() {
        Alcance alcance = alcanceRedes.actual();
        if (alcance.todas()) {
            return clienteRepository.findZonas();
        }
        return clienteRepository.findAll().stream()
                .filter(alcance::puedeVer)
                .map(Cliente::getZona)
                .filter(zona -> zona != null)
                .distinct()
                .sorted()
                .toList();
    }

    // Con el prefijo de la red (sin red: "C-"). El número más alto usado alguna vez con ese prefijo + 1.
    // No reutiliza códigos de retirados: para darle un código antiguo a otra persona está "reasignar código".
    @Transactional(readOnly = true)
    public SiguienteCodigoResponse siguienteCodigo(Integer redId) {
        String prefijo = PREFIJO_SIN_RED;
        if (redId != null) {
            prefijo = redRepository.findById(redId)
                    .orElseThrow(() -> new RecursoNoEncontradoException("No existe una red con el id " + redId + "."))
                    .getPrefijoCodigo();
        }
        String buscado = prefijo;
        long mayor = clienteRepository.findAllCodigos().stream()
                .map(CODIGO_NUMERICO::matcher)
                .filter(m -> m.matches() && m.group(1).equals(buscado))
                .mapToLong(m -> Long.parseLong(m.group(2)))
                .max()
                .orElse(0);
        return new SiguienteCodigoResponse(String.format("%s%02d", prefijo, mayor + 1));
    }

    // 403 si el cliente es de una red que el usuario no tiene asignada
    @Transactional(readOnly = true)
    public ClienteDetalleResponse detalle(Integer id) {
        Cliente cliente = buscar(id);
        alcanceRedes.actual().verificar(cliente);
        return aDetalle(cliente);
    }

    // ---------- Crear y editar ----------

    @Transactional
    public ClienteDetalleResponse crear(ClienteRequest request) {
        Cliente cliente = new Cliente();
        validarYAplicar(cliente, request.codigo(), request, null, null, null, new ArrayList<>());
        cliente.setSinAviso(Boolean.TRUE.equals(request.sinAviso()));
        clienteRepository.save(cliente);
        cargoService.sincronizar(cliente); // sus cargos desde su fecha de inicio
        actualizarColas(cliente);
        return aDetalle(cliente, Optional.empty());
    }

    @Transactional
    public ClienteDetalleResponse editar(Integer id, ClienteRequest request) {
        Cliente cliente = buscarVigente(id);
        Optional<Usuario> cuenta = usuarioRepository.findByClienteId(id);

        validarYAplicar(cliente, request.codigo(), request, id, cliente.getPlan(), cliente.getCodigo(),
                new ArrayList<>());
        cliente.setSinAviso(Boolean.TRUE.equals(request.sinAviso()));
        cargoService.sincronizar(cliente); // si cambió su fecha de inicio (el cambio de plan rige el mes que viene)
        actualizarColas(cliente);

        // El usuario de acceso NO cambia con el celular: se cambia aparte ("Cambiar usuario")
        cuenta.ifPresent(usuario -> usuario.setNombreMostrar(cliente.getNombres()));
        return aDetalle(cliente, cuenta);
    }

    // ---------- Cambios de estado ----------

    @Transactional
    public ClienteDetalleResponse suspender(Integer id) {
        Cliente cliente = buscarVigente(id);
        if (cliente.getEstado() != EstadoCliente.ACTIVO) {
            throw new ReglaNegocioException("Solo se puede suspender a un cliente activo.");
        }
        cliente.setEstado(EstadoCliente.SUSPENDIDO);
        actualizarColas(cliente);
        return aDetalle(cliente);
    }

    @Transactional
    public ClienteDetalleResponse reactivar(Integer id) {
        Cliente cliente = buscarVigente(id);
        if (cliente.getEstado() != EstadoCliente.SUSPENDIDO) {
            throw new ReglaNegocioException("Solo se puede reactivar a un cliente suspendido.");
        }
        cliente.setEstado(EstadoCliente.ACTIVO);
        actualizarColas(cliente);
        return aDetalle(cliente);
    }

    @Transactional
    public ClienteDetalleResponse retirar(Integer id) {
        Cliente cliente = buscarVigente(id);
        marcarRetirado(cliente);
        cargoService.sincronizar(cliente);
        actualizarColas(cliente);
        return aDetalle(cliente);
    }

    // Todo en UNA transacción: si algo falla, no queda ni el anterior retirado ni el nuevo creado.
    @Transactional
    public ClienteDetalleResponse reasignarCodigo(Integer id, ReasignarCodigoRequest request) {
        Cliente anterior = buscarVigente(id);

        // Primero se valida la persona nueva. La IP del anterior cuenta como libre porque se va a retirar.
        Cliente nuevo = new Cliente();
        validarYAplicar(nuevo, anterior.getCodigo(), request, anterior.getId(), null, anterior.getCodigo(),
                new ArrayList<>());

        marcarRetirado(anterior);
        // flush: guarda YA el retiro, para que MySQL libere codigo_vigente antes de insertar
        // al nuevo. Sin esto, el UNIQUE de codigo_vigente rechazaría el INSERT.
        clienteRepository.saveAndFlush(anterior);
        clienteRepository.save(nuevo);
        cargoService.sincronizar(anterior);
        cargoService.sincronizar(nuevo);
        // La cola (mismo nombre) pasa a la persona nueva; si cambió de red, la anterior se deshabilita
        actualizarColas(nuevo);
        actualizarColas(anterior);
        return aDetalle(nuevo, Optional.empty());
    }

    // ---------- Migrar a otra red ----------

    // Cambia la red (MikroTik), el código, la IP y, si se elige, el plan. Es el MISMO cliente:
    // sus pagos y cargos siguen con su id, así que el historial se conserva.
    // Los pagos anteriores a la fecha de migración siguen en la Caja de la red anterior
    // (CajaService.registrarIngresoDePago decide la caja según la fecha de cada pago).
    @Transactional
    public ClienteDetalleResponse migrarCliente(Integer id, MigrarClienteRequest request) {
        Cliente cliente = buscarVigente(id);
        if (cliente.getEstado() != EstadoCliente.ACTIVO) {
            throw new ReglaNegocioException("Solo se puede migrar a un cliente activo. Este cliente está "
                    + cliente.getEstado().name().toLowerCase(Locale.ROOT) + ".");
        }
        Red redAnterior = cliente.getRed();
        if (redAnterior == null) {
            throw new ReglaNegocioException("El cliente no tiene red asignada. Usa Editar para asignarle una red.");
        }
        Red redNueva = redRepository.findById(request.redId())
                .orElseThrow(() -> new ReglaNegocioException("No existe la red elegida."));
        if (redNueva.getId().equals(redAnterior.getId())) {
            throw new ReglaNegocioException("El cliente ya está en la red " + redAnterior.getNombre() + ".");
        }

        // Guardamos el código anterior ANTES de validar: la validación cambia el cliente.
        String codigoAnterior = cliente.getCodigo();
        Integer planId = request.planId() != null ? request.planId() : cliente.getPlan().getId();

        // Mismas reglas que al crear: código con el prefijo de la red nueva y libre, IP libre, cola libre,
        // y plan de la red nueva o de todas. planActual = null: el plan actual cuenta como plan nuevo.
        DatosMigracion datos = new DatosMigracion(cliente, request.nuevaIp(), planId, redNueva.getId());
        validarYAplicar(cliente, request.nuevoCodigo(), datos, id, null, codigoAnterior, new ArrayList<>());

        cliente.setMigradoDesdeRed(redAnterior);
        cliente.setMigradoDesdeCodigo(codigoAnterior);
        cliente.setFechaMigracion(CajaService.hoy());
        cargoService.sincronizar(cliente); // el precio del plan nuevo rige desde el mes que viene
        actualizarColas(cliente);          // cola nueva en la red nueva; la vieja se deshabilita y se corta
        return aDetalle(cliente);
    }

    // Datos que no cambian al migrar (nombre, celular, día de pago...) tomados del propio cliente,
    // junto con la red, IP y plan nuevos. Sin nombre de cola: se usa el código nuevo.
    private record DatosMigracion(Cliente cliente, String ipNueva, Integer planId, Integer redId)
            implements DatosCliente {

        @Override
        public String nombres() {
            return cliente.getNombres();
        }

        @Override
        public String celular() {
            return cliente.getCelular();
        }

        @Override
        public String referencia() {
            return cliente.getReferencia();
        }

        @Override
        public String zona() {
            return cliente.getZona();
        }

        @Override
        public Integer diaPago() {
            return cliente.getDiaPago();
        }

        @Override
        public LocalDate fechaInicio() {
            return cliente.getFechaInicio();
        }

        @Override
        public String ip() {
            return ipNueva;
        }

        @Override
        public String nombreCola() {
            return null;
        }
    }

    // ---------- Validación ----------

    // Revisa todo y junta TODOS los problemas antes de avisar, para corregirlos de una vez.
    // idExcluir: el propio cliente al editar (o el que se retira al reasignar).
    // planActual: al editar, conservar el mismo plan está permitido aunque esté desactivado o sea de otra red.
    // codigoActual: al editar o reasignar, conservar el código está permitido aunque no tenga el prefijo de su red.
    private void validarYAplicar(Cliente cliente, String codigoRecibido, DatosCliente datos,
                                 Integer idExcluir, Plan planActual, String codigoActual, List<String> problemas) {
        String codigo = codigoRecibido == null ? "" : codigoRecibido.trim().toUpperCase(Locale.ROOT);
        boolean formatoOk = codigoValido(codigo);
        if (!formatoOk) {
            problemas.add("El código debe ser el prefijo de la red y letras o números (ej: C-07, CP-10 o CP-W2).");
        } else if (codigoEnUso(codigo, idExcluir)) {
            problemas.add("El código " + codigo + " ya lo tiene otro cliente vigente.");
        }

        String celular = limpiarCelular(datos.celular());
        if (celular != null && !FORMATO_CELULAR.matcher(celular).matches()) {
            problemas.add("El celular debe tener 9 dígitos y empezar con 9 (ej: 987654321).");
        }

        String ip = limpiarTexto(datos.ip());
        if (ip != null) {
            if (!FORMATO_IPV4.matcher(ip).matches()) {
                problemas.add("La IP no es una IPv4 válida (ej: 192.168.1.20).");
            } else if (ipEnUso(ip, idExcluir)) {
                problemas.add("La IP " + ip + " ya la usa otro cliente vigente.");
            }
        }

        Plan plan = null;
        try {
            plan = planActual != null && planActual.getId().equals(datos.planId())
                    ? planActual
                    : planService.obtenerParaClienteNuevo(datos.planId());
        } catch (ReglaNegocioException | RecursoNoEncontradoException e) {
            problemas.add(e.getMessage());
        }

        // Red (negocio y MikroTik) y nombre de su cola. Sin nombre, la cola se llama como el código.
        // Sin IP también puede tener red: cuenta para esa red, pero no tiene cola en el MikroTik hasta tener IP.
        Red red = null;
        String nombreCola = null;
        if (datos.redId() != null) {
            red = redRepository.findById(datos.redId()).orElse(null);
            if (red == null) {
                problemas.add("No existe la red elegida.");
            } else {
                if (formatoOk && !codigo.equals(codigoActual) && !codigo.startsWith(red.getPrefijoCodigo())) {
                    problemas.add("Los códigos de la red " + red.getNombre() + " empiezan con "
                            + red.getPrefijoCodigo() + " (ej: " + red.getPrefijoCodigo() + "07).");
                }
                nombreCola = limpiarTexto(datos.nombreCola());
                if (nombreCola == null) {
                    nombreCola = codigo;
                }
                if (!FORMATO_NOMBRE_COLA.matcher(nombreCola).matches()) {
                    problemas.add("El nombre de la cola solo puede tener letras, números, punto, guion y guion bajo (sin espacios).");
                } else if (RedService.esColaProtegida(red, nombreCola)) {
                    problemas.add("La cola \"" + nombreCola + "\" es la cola padre o una cola protegida de la red: elige otro nombre.");
                } else if (clienteRepository.colaEnUso(red.getId(), nombreCola, idExcluir)) {
                    problemas.add("La cola \"" + nombreCola + "\" ya la usa otro cliente vigente de esa red.");
                }
            }
        }

        // El plan debe ser de su red o "de todas las redes" (conservar el plan actual siempre se permite)
        if (plan != null && plan != planActual && plan.getRed() != null
                && (red == null || !plan.getRed().getId().equals(red.getId()))) {
            problemas.add("El plan \"" + plan.getNombre() + "\" es de la red " + plan.getRed().getNombre()
                    + ": elige un plan de la red del cliente o de todas las redes.");
        }

        if (!problemas.isEmpty()) {
            throw new ReglaNegocioException("Revisa los datos del cliente.", problemas);
        }

        cliente.setCodigo(codigo);
        cliente.setNombres(limpiarTexto(datos.nombres()));
        cliente.setCelular(celular);
        cliente.setReferencia(limpiarTexto(datos.referencia()));
        cliente.setZona(normalizarZona(datos.zona()));
        cliente.setPlan(plan);
        cliente.setDiaPago(datos.diaPago());
        cliente.setFechaInicio(datos.fechaInicio());
        cliente.setIp(ip);
        cliente.setRed(red);
        cliente.setNombreCola(nombreCola);
    }

    private boolean codigoEnUso(String codigo, Integer idExcluir) {
        return idExcluir == null
                ? clienteRepository.existsByCodigoVigente(codigo)
                : clienteRepository.existsByCodigoVigenteAndIdNot(codigo, idExcluir);
    }

    private boolean ipEnUso(String ip, Integer idExcluir) {
        return idExcluir == null
                ? clienteRepository.existsByIpAndEstadoNot(ip, EstadoCliente.RETIRADO)
                : clienteRepository.existsByIpAndEstadoNotAndIdNot(ip, EstadoCliente.RETIRADO, idExcluir);
    }

    // ---------- Utilidades ----------

    // Estado deseado de sus colas en el MikroTik (y acciones, si la red está en modo Control)
    private void actualizarColas(Cliente cliente) {
        sincronizacionService.alCambiarCliente(cliente, MotivoAccion.CAMBIO, null);
    }

    // Estado RETIRADO + fecha de retiro (MySQL exige las dos juntas) + cuenta desactivada
    private void marcarRetirado(Cliente cliente) {
        cliente.setEstado(EstadoCliente.RETIRADO);
        cliente.setFechaRetiro(LocalDate.now());
        usuarioRepository.findByClienteId(cliente.getId()).ifPresent(usuario -> usuario.setActivo(false));
    }

    private Cliente buscar(Integer id) {
        return clienteRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe un cliente con el id " + id + "."));
    }

    // Un cliente retirado queda como historial: ya no se edita ni cambia de estado
    private Cliente buscarVigente(Integer id) {
        Cliente cliente = buscar(id);
        if (cliente.getEstado() == EstadoCliente.RETIRADO) {
            throw new ReglaNegocioException("El cliente " + cliente.getCodigo()
                    + " está retirado: se conserva como historial y ya no se puede modificar.");
        }
        return cliente;
    }

    // Si ya existe "Zona Norte", escribir "zona norte" usa la misma forma (evita duplicados en el filtro)
    private String normalizarZona(String zona) {
        String limpia = limpiarTexto(zona);
        if (limpia == null) {
            return null;
        }
        return clienteRepository.findZonas().stream()
                .filter(limpia::equalsIgnoreCase)
                .findFirst()
                .orElse(limpia);
    }

    // null o solo espacios -> null; si no, sin espacios de sobra
    private static String limpiarTexto(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        return texto.trim().replaceAll("\\s+", " ");
    }

    // "987 654-321" -> "987654321"
    private static String limpiarCelular(String celular) {
        if (celular == null) {
            return null;
        }
        String soloDigitos = celular.replaceAll("[\\s-]", "");
        return soloDigitos.isEmpty() ? null : soloDigitos;
    }

    // En LIKE, % y _ son comodines: se escapan para buscarlos como texto normal
    private static String escaparLike(String texto) {
        return texto.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    static boolean codigoValido(String codigo) {
        return codigo != null && FORMATO_CODIGO.matcher(codigo).matches();
    }

    // Los códigos con letras (CP-W2) van después de los numéricos de su prefijo
    private static long numeroDeCodigo(String codigo) {
        Matcher m = CODIGO_NUMERICO.matcher(codigo);
        return m.matches() ? Long.parseLong(m.group(2)) : Long.MAX_VALUE;
    }

    private static String prefijoDeCodigo(String codigo) {
        Matcher m = FORMATO_CODIGO.matcher(codigo);
        return m.matches() ? m.group(1) : codigo;
    }

    private ClienteResumenResponse aResumen(Cliente c) {
        return new ClienteResumenResponse(c.getId(), c.getCodigo(), c.getNombres(), c.getZona(),
                c.getPlan().getNombre(), c.getDiaPago(), c.getEstado());
    }

    private ClienteDetalleResponse aDetalle(Cliente cliente) {
        return aDetalle(cliente, usuarioRepository.findByClienteId(cliente.getId()));
    }

    private ClienteDetalleResponse aDetalle(Cliente c, Optional<Usuario> cuenta) {
        Plan plan = c.getPlan();
        return new ClienteDetalleResponse(c.getId(), c.getCodigo(), c.getNombres(), c.getCelular(),
                c.getReferencia(), c.getZona(),
                new ClienteDetalleResponse.PlanDelCliente(plan.getId(), plan.getNombre(), plan.getPrecio(),
                        plan.getActivo()),
                c.getDiaPago(), c.getFechaInicio(), c.getFechaRetiro(), c.getIp(), c.getEstado(),
                cuenta.map(u -> new ClienteDetalleResponse.CuentaDelCliente(u.getUsername(), u.getActivo(),
                        u.getDebeCambiarPassword())).orElse(null),
                c.getRed() == null ? null
                        : new ClienteDetalleResponse.RedDelCliente(c.getRed().getId(), c.getRed().getNombre()),
                c.getNombreCola(), c.getCorteManual(), c.getSinAviso(),
                c.getMigradoDesdeRed() == null ? null
                        : new ClienteDetalleResponse.MigracionDelCliente(c.getMigradoDesdeRed().getNombre(),
                        c.getMigradoDesdeCodigo(), c.getFechaMigracion()));
    }
}
