package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.AjusteRequest;
import com.escuderoseyner.wisp.dto.AjusteResponse;
import com.escuderoseyner.wisp.dto.AplicacionResponse;
import com.escuderoseyner.wisp.dto.EstadoCuentaResponse;
import com.escuderoseyner.wisp.dto.EstadoMes;
import com.escuderoseyner.wisp.dto.MesResponse;
import com.escuderoseyner.wisp.dto.PagoResponse;
import com.escuderoseyner.wisp.dto.RegistrarPagoRequest;
import com.escuderoseyner.wisp.dto.ResumenMesResponse;
import com.escuderoseyner.wisp.dto.SimulacionPagoResponse;
import com.escuderoseyner.wisp.dto.SimularPagoRequest;
import com.escuderoseyner.wisp.model.CargoAjuste;
import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.EstadoCliente;
import com.escuderoseyner.wisp.model.Pago;
import com.escuderoseyner.wisp.model.PagoAplicacion;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.repository.CargoAjusteRepository;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.PagoAplicacionRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

// Cargos fijos + abonos. Cada mes, cada cliente tiene un CARGO (precio de su plan en ese momento).
// Un pago es un ABONO: solo un monto, que se aplica al mes más antiguo pendiente (ver RepartoAbonos).
// En la base de datos el mes se guarda como su primer día (2026-10-01 = octubre); aquí se trabaja
// con YearMonth y en JSON viaja como "2026-10".
@Service
public class PagoService {

    private final PagoRepository pagoRepository;
    private final ClienteRepository clienteRepository;
    private final UsuarioRepository usuarioRepository;
    private final CargoRepository cargoRepository;
    private final CargoAjusteRepository ajusteRepository;
    private final PagoAplicacionRepository aplicacionRepository;
    private final CargoService cargoService;
    private final ConfiguracionService configuracionService;
    private final CajaService cajaService;
    private final AlcanceRedes alcanceRedes;

    public PagoService(PagoRepository pagoRepository, ClienteRepository clienteRepository,
                       UsuarioRepository usuarioRepository, CargoRepository cargoRepository,
                       CargoAjusteRepository ajusteRepository, PagoAplicacionRepository aplicacionRepository,
                       CargoService cargoService, ConfiguracionService configuracionService,
                       CajaService cajaService, AlcanceRedes alcanceRedes) {
        this.pagoRepository = pagoRepository;
        this.clienteRepository = clienteRepository;
        this.usuarioRepository = usuarioRepository;
        this.cargoRepository = cargoRepository;
        this.ajusteRepository = ajusteRepository;
        this.aplicacionRepository = aplicacionRepository;
        this.cargoService = cargoService;
        this.configuracionService = configuracionService;
        this.cajaService = cajaService;
        this.alcanceRedes = alcanceRedes;
    }

    // ---------- Pantalla de pagos de un mes ----------

    // redId null = todas las redes que puede ver el usuario; otra red que no tiene asignada = 403
    @Transactional(readOnly = true)
    public ResumenMesResponse resumenDelMes(String periodoTexto, Integer redId) {
        YearMonth mes = periodoTexto == null || periodoTexto.isBlank() ? YearMonth.now() : parsearMes(periodoTexto);
        return resumenFiltrado(mes, alcanceRedes.actual().filtro(redId));
    }

    // Solo cuentan los clientes del filtro: el esperado, el cobrado, el pendiente y las filas
    @Transactional(readOnly = true)
    public ResumenMesResponse resumenFiltrado(YearMonth mes, Alcance.FiltroRed filtro) {
        int tolerancia = configuracionService.diasTolerancia();
        LocalDate hoy = LocalDate.now();

        Map<Integer, SaldoCargo> cargoPorCliente = cargoRepository.findSaldosDelPeriodo(mes.atDay(1)).stream()
                .map(SaldoCargo::de)
                .collect(Collectors.toMap(SaldoCargo::clienteId, Function.identity()));

        List<ResumenMesResponse.FilaMes> filas = new ArrayList<>();
        BigDecimal esperado = BigDecimal.ZERO;
        BigDecimal pendiente = BigDecimal.ZERO;
        int pagados = 0;
        int pendientes = 0;
        int vencidos = 0;

        // Los que tienen un cargo ese mes (incluye retirados después, que ese mes todavía eran clientes)
        List<Cliente> delMes = clienteRepository.findConCargoEn(mes.atDay(1)).stream()
                .filter(filtro::incluye)
                .sorted(ClienteService.POR_CODIGO)
                .toList();
        for (Cliente cliente : delMes) {
            SaldoCargo cargo = cargoPorCliente.get(cliente.getId());
            if (cargo == null) {
                continue;
            }
            EstadoMes estado = estadoDe(cliente, cargo, tolerancia, hoy);
            switch (estado) {
                case PAGADO -> pagados++;
                case PENDIENTE -> pendientes++;
                case VENCIDO -> vencidos++;
                default -> {
                }
            }
            esperado = esperado.add(cargo.total());
            pendiente = pendiente.add(cargo.pendiente());
            filas.add(new ResumenMesResponse.FilaMes(cliente.getId(), cliente.getCodigo(), cliente.getNombres(),
                    cliente.getZona(), cliente.getPlan().getNombre(), cargo.total(), cargo.abonado(),
                    cargo.pendiente(), estado, CalculadoraEstadoMes.vencimiento(cliente, mes, tolerancia),
                    cliente.getEstado() == EstadoCliente.RETIRADO));
        }

        // Cobrado = abonos RECIBIDOS ese mes (como en la Caja), sin importar a qué mes se aplicaron
        BigDecimal cobrado = pagoRepository.findRecibidosEntre(mes.atDay(1), mes.atEndOfMonth()).stream()
                .filter(p -> filtro.incluye(p.getCliente()))
                .map(Pago::getMonto)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new ResumenMesResponse(mes.toString(), configuracionService.moneda(), esperado, cobrado, pendiente,
                pagados, pendientes, vencidos, filas);
    }

    // ---------- Estado de cuenta de un cliente ----------

    // Para el personal: 403 si el cliente es de una red que no tiene asignada
    @Transactional(readOnly = true)
    public EstadoCuentaResponse estadoDeCuentaParaPersonal(Integer clienteId) {
        alcanceRedes.actual().verificar(buscarCliente(clienteId));
        return estadoDeCuenta(clienteId);
    }

    // Sin revisar la red: lo usa el portal, que ya se limita al propio cliente
    @Transactional(readOnly = true)
    public EstadoCuentaResponse estadoDeCuenta(Integer clienteId) {
        Cliente cliente = buscarCliente(clienteId);
        int tolerancia = configuracionService.diasTolerancia();
        LocalDate hoy = LocalDate.now();

        Map<Integer, List<AjusteResponse>> ajustesPorCargo = ajusteRepository.findDeCliente(clienteId).stream()
                .collect(Collectors.groupingBy(a -> a.getCargo().getId(),
                        Collectors.mapping(this::aAjuste, Collectors.toList())));

        // Del mes más reciente al más antiguo
        List<SaldoCargo> saldos = cargoService.saldos(clienteId).stream()
                .sorted(Comparator.comparing(SaldoCargo::periodo).reversed())
                .toList();
        List<MesResponse> meses = new ArrayList<>();
        BigDecimal totalPendiente = BigDecimal.ZERO;
        BigDecimal deudaVencida = BigDecimal.ZERO;
        int mesesVencidos = 0;
        for (SaldoCargo s : saldos) {
            EstadoMes estado = estadoDe(cliente, s, tolerancia, hoy);
            if (estado == EstadoMes.VENCIDO) {
                mesesVencidos++;
                deudaVencida = deudaVencida.add(s.pendiente());
            }
            totalPendiente = totalPendiente.add(s.pendiente());
            meses.add(new MesResponse(s.cargoId(), s.periodo().toString(), estado,
                    CalculadoraEstadoMes.vencimiento(cliente, s.periodo(), tolerancia), s.monto(), s.ajustes(),
                    s.total(), s.abonado(), s.pendiente(), ajustesPorCargo.getOrDefault(s.cargoId(), List.of())));
        }

        Map<Integer, List<PagoAplicacion>> aplicacionesPorPago = aplicacionRepository.findDeCliente(clienteId).stream()
                .collect(Collectors.groupingBy(a -> a.getPago().getId()));
        List<PagoResponse> historial = pagoRepository.findHistorialDeCliente(clienteId).stream()
                .map(p -> aResponse(p, aplicacionesPorPago.getOrDefault(p.getId(), List.of())))
                .toList();
        BigDecimal saldoAFavor = historial.stream().map(PagoResponse::aFavor).reduce(BigDecimal.ZERO, BigDecimal::add);

        return new EstadoCuentaResponse(
                new EstadoCuentaResponse.ClienteDelPago(cliente.getId(), cliente.getCodigo(), cliente.getNombres(),
                        cliente.getPlan().getNombre(), cliente.getPlan().getPrecio(), cliente.getEstado()),
                configuracionService.moneda(),
                meses,
                historial,
                totalPendiente,
                deudaVencida,
                mesesVencidos,
                saldoAFavor);
    }

    // ---------- Simular, registrar y eliminar ----------

    // Cómo se repartiría el monto, sin guardar el abono. Pone al día sus cargos antes de calcular.
    @Transactional
    public SimulacionPagoResponse simular(SimularPagoRequest request) {
        Cliente cliente = buscarCliente(request.clienteId());
        alcanceRedes.actual().verificar(cliente); // un operador solo ve clientes de sus redes
        cargoService.sincronizar(cliente);

        List<SaldoCargo> cargos = cargoService.saldos(cliente.getId());
        List<RepartoAbonos.Abono> abonos = List.of(new RepartoAbonos.Abono(null, request.monto()));
        List<RepartoAbonos.Aplicacion> reparto = RepartoAbonos.repartir(abonos, cargos);
        BigDecimal sobrante = RepartoAbonos.sobrante(abonos, reparto);
        BigDecimal saldoAnterior = cargoService.abonosDisponibles(cliente.getId()).stream()
                .map(RepartoAbonos.Abono::disponible)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        String moneda = configuracionService.moneda();

        List<SimulacionPagoResponse.RepartoMes> meses = reparto.stream()
                .map(a -> {
                    BigDecimal pendienteAntes = cargos.stream().filter(c -> c.cargoId().equals(a.cargoId()))
                            .findFirst().map(SaldoCargo::pendiente).orElse(a.monto());
                    return new SimulacionPagoResponse.RepartoMes(a.periodo().toString(), a.monto(), pendienteAntes,
                            a.monto().compareTo(pendienteAntes) >= 0);
                })
                .toList();
        return new SimulacionPagoResponse(moneda, request.monto(), meses, saldoAnterior.add(sobrante),
                RepartoAbonos.texto(reparto, cargos, sobrante, moneda, YearMonth.now()));
    }

    // El abono entra a la caja de su red por el monto exacto y se reparte a sus meses, todo junto
    @Transactional
    public EstadoCuentaResponse registrar(RegistrarPagoRequest request, String usernameAdmin) {
        Cliente cliente = buscarCliente(request.clienteId());
        alcanceRedes.actual().verificar(cliente); // un operador solo registra pagos de sus redes
        Usuario admin = usuarioRepository.findByUsername(usernameAdmin)
                .orElseThrow(CredencialesInvalidasException::new);
        cargoService.sincronizar(cliente);

        Pago pago = new Pago();
        pago.setCliente(cliente);
        pago.setMonto(request.monto());
        pago.setFechaPago(request.fechaPago());
        pago.setMetodo(request.metodo());
        pago.setObservacion(request.observacion() == null || request.observacion().isBlank()
                ? null
                : request.observacion().trim());
        pago.setRegistradoPor(admin);
        pagoRepository.saveAndFlush(pago);
        cajaService.registrarIngresoDePago(pago); // misma transacción: si falla, no se guarda el abono
        cargoService.aplicarSaldo(cliente.getId());
        return estadoDeCuenta(cliente.getId());
    }

    // Para corregir un abono registrado por error: sus meses vuelven a quedar pendientes
    @Transactional
    public void eliminar(Integer pagoId) {
        Pago pago = pagoRepository.findById(pagoId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe un pago con el id " + pagoId + "."));
        alcanceRedes.actual().verificar(pago.getCliente());
        Integer clienteId = pago.getCliente().getId();
        aplicacionRepository.eliminarDePago(pago.getId());
        cajaService.eliminarIngresoDePago(pago.getId()); // primero el ingreso de la caja (FK al pago)
        pagoRepository.delete(pago);
        pagoRepository.flush();
        cargoService.aplicarSaldo(clienteId);
    }

    // ---------- Ajustes (solo ADMIN) ----------

    @Transactional
    public EstadoCuentaResponse ajustar(Integer cargoId, AjusteRequest request, String usernameAdmin) {
        return estadoDeCuenta(cargoService.ajustar(cargoId, request, usernameAdmin));
    }

    // ---------- Utilidades ----------

    // Estado de un mes con cargo: PAGADO si lo abonado lo cubre; si no, PENDIENTE o VENCIDO según la fecha
    private static EstadoMes estadoDe(Cliente cliente, SaldoCargo cargo, int tolerancia, LocalDate hoy) {
        if (cargo.pagado()) {
            return EstadoMes.PAGADO;
        }
        return hoy.isAfter(CalculadoraEstadoMes.vencimiento(cliente, cargo.periodo(), tolerancia))
                ? EstadoMes.VENCIDO
                : EstadoMes.PENDIENTE;
    }

    private Cliente buscarCliente(Integer id) {
        return clienteRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe un cliente con el id " + id + "."));
    }

    private YearMonth parsearMes(String texto) {
        try {
            return YearMonth.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new ReglaNegocioException("El mes \"" + texto + "\" no es válido. Usa el formato AAAA-MM (ej: 2026-10).");
        }
    }

    private AjusteResponse aAjuste(CargoAjuste a) {
        return new AjusteResponse(a.getId(), a.getMonto(), a.getMotivo(), a.getUsuario().getNombreMostrar(),
                a.getCreadoEn());
    }

    private PagoResponse aResponse(Pago pago, List<PagoAplicacion> aplicaciones) {
        List<AplicacionResponse> aplicadoA = aplicaciones.stream()
                .sorted(Comparator.comparing(a -> a.getCargo().getPeriodo()))
                .map(a -> new AplicacionResponse(YearMonth.from(a.getCargo().getPeriodo()).toString(), a.getMonto()))
                .toList();
        BigDecimal aplicado = aplicadoA.stream().map(AplicacionResponse::monto).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PagoResponse(pago.getId(), pago.getMonto(), pago.getFechaPago(), pago.getMetodo(),
                pago.getObservacion(), pago.getRegistradoPor().getNombreMostrar(), aplicadoA,
                pago.getMonto().subtract(aplicado).max(BigDecimal.ZERO));
    }
}
