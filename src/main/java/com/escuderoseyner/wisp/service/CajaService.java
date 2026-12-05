package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.CajaCombinadaResponse;
import com.escuderoseyner.wisp.dto.CajaDetalleResponse;
import com.escuderoseyner.wisp.dto.CajaResumenResponse;
import com.escuderoseyner.wisp.dto.DescuentoCajaRequest;
import com.escuderoseyner.wisp.dto.HistorialCajaResponse;
import com.escuderoseyner.wisp.dto.MovimientoCajaResponse;
import com.escuderoseyner.wisp.dto.RetiroCajaRequest;
import com.escuderoseyner.wisp.model.Caja;
import com.escuderoseyner.wisp.model.CajaMovimiento;
import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.Pago;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.model.TipoMovimientoCaja;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.repository.CajaMovimientoRepository;
import com.escuderoseyner.wisp.repository.CajaRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

// Caja de una red: sube con cada abono de sus clientes (por el monto exacto),
// baja con el pago mensual de Starlink y con retiros.
// El saldo nunca se guarda: siempre es la suma de los movimientos.
// La caja combinada junta las redes marcadas "caja combinada" (script 017) en una sola vista de lectura
// y en el historial, cada movimiento dice de qué red es.
@Service
public class CajaService {

    // Las fechas de la caja (hoy, día del descuento) son siempre las de Perú, aunque el servidor esté en UTC
    public static final ZoneId ZONA = ZoneId.of("America/Lima");

    // Solo para los descuentos nuevos: los que ya existen conservan su texto
    private static final String DESCRIPCION_DESCUENTO = "Pago mensual de Starlink";

    private final CajaRepository cajaRepository;
    private final CajaMovimientoRepository movimientoRepository;
    private final UsuarioRepository usuarioRepository;
    private final PagoRepository pagoRepository;
    private final ConfiguracionService configuracionService;
    private final AlcanceRedes alcanceRedes;

    public CajaService(CajaRepository cajaRepository, CajaMovimientoRepository movimientoRepository,
                       UsuarioRepository usuarioRepository, PagoRepository pagoRepository,
                       ConfiguracionService configuracionService, AlcanceRedes alcanceRedes) {
        this.cajaRepository = cajaRepository;
        this.movimientoRepository = movimientoRepository;
        this.usuarioRepository = usuarioRepository;
        this.pagoRepository = pagoRepository;
        this.configuracionService = configuracionService;
        this.alcanceRedes = alcanceRedes;
    }

    public static LocalDate hoy() {
        return LocalDate.now(ZONA);
    }

    // ---------- Consultas ----------

    // Solo las cajas de las redes que puede ver el usuario
    @Transactional(readOnly = true)
    public List<CajaResumenResponse> listar() {
        String moneda = configuracionService.moneda();
        Alcance alcance = alcanceRedes.actual();
        return cajaRepository.findTodasConRed().stream()
                .filter(c -> alcance.puedeVer(c.getRed().getId()))
                .map(c -> new CajaResumenResponse(c.getId(), c.getRed().getId(), c.getRed().getNombre(), moneda,
                        saldo(movimientoRepository.sumarPorTipo(c.getId()))))
                .toList();
    }

    @Transactional(readOnly = true)
    public CajaDetalleResponse detalle(Integer cajaId) {
        Caja caja = buscarCajaVisible(cajaId);
        LocalDate hoy = hoy();
        YearMonth mes = YearMonth.from(hoy);
        Map<TipoMovimientoCaja, BigDecimal> delMes =
                totales(movimientoRepository.sumarPorTipoEntre(cajaId, mes.atDay(1), mes.atEndOfMonth()));

        return new CajaDetalleResponse(caja.getId(), caja.getRed().getId(), caja.getRed().getNombre(),
                configuracionService.moneda(),
                saldo(movimientoRepository.sumarPorTipo(cajaId)),
                mes.toString(),
                delMes.get(TipoMovimientoCaja.INGRESO_PAGO),
                delMes.get(TipoMovimientoCaja.DESCUENTO_MENSUAL),
                delMes.get(TipoMovimientoCaja.RETIRO),
                new CajaDetalleResponse.Descuento(caja.getDescuentoMonto(), caja.getDescuentoDia(),
                        caja.getDescuentoActivo(), caja.getDescuentoDesde(), proximoDescuento(caja, hoy)));
    }

    // mesTexto "2026-10" o vacío (todo). El saldo de cada fila se acumula en orden de fecha e id;
    // la lista se devuelve del más reciente al más antiguo.
    @Transactional(readOnly = true)
    public HistorialCajaResponse historial(Integer cajaId, String mesTexto) {
        return historialDe(List.of(buscarCajaVisible(cajaId)), mesTexto);
    }

    // ---------- Caja combinada ----------

    // Las cajas de las redes marcadas "caja combinada" que el usuario puede ver (en orden de nombre)
    private List<Caja> cajasCombinadas() {
        Alcance alcance = alcanceRedes.actual();
        return cajaRepository.findTodasConRed().stream()
                .filter(c -> Boolean.TRUE.equals(c.getRed().getCajaCombinada()) && alcance.puedeVer(c.getRed().getId()))
                .toList();
    }

    // Una fila por red (con su Starlink) y los totales sumados. El nombre junta las redes: "Shiaunto + Porvenir".
    // La pantalla muestra la opción solo si son dos o más.
    @Transactional(readOnly = true)
    public CajaCombinadaResponse combinada() {
        List<CajaDetalleResponse> cajas = cajasCombinadas().stream()
                .map(c -> detalle(c.getId()))
                .toList();
        BigDecimal saldo = BigDecimal.ZERO;
        BigDecimal ingresos = BigDecimal.ZERO;
        BigDecimal descuentos = BigDecimal.ZERO;
        BigDecimal retiros = BigDecimal.ZERO;
        for (CajaDetalleResponse caja : cajas) {
            saldo = saldo.add(caja.saldo());
            ingresos = ingresos.add(caja.ingresosMes());
            descuentos = descuentos.add(caja.descuentosMes());
            retiros = retiros.add(caja.retirosMes());
        }
        String nombre = cajas.stream().map(CajaDetalleResponse::redNombre).collect(Collectors.joining(" + "));
        return new CajaCombinadaResponse(nombre, configuracionService.moneda(), YearMonth.from(hoy()).toString(),
                saldo, ingresos, descuentos, retiros, cajas);
    }

    // Movimientos de todas las cajas combinadas, con el saldo sumado de todas ellas
    @Transactional(readOnly = true)
    public HistorialCajaResponse historialCombinado(String mesTexto) {
        return historialDe(cajasCombinadas(), mesTexto);
    }

    // Una o varias cajas. Con varias, el saldo inicial es la suma de los saldos de antes del mes.
    private HistorialCajaResponse historialDe(List<Caja> cajas, String mesTexto) {
        YearMonth mes = mesTexto == null || mesTexto.isBlank() ? null : parsearMes(mesTexto);

        BigDecimal saldo = BigDecimal.ZERO;
        List<CajaMovimiento> movimientos = new ArrayList<>();
        Map<Integer, Caja> cajasPorId = new HashMap<>();
        for (Caja caja : cajas) {
            Integer id = caja.getId();
            cajasPorId.put(id, caja);
            if (mes == null) {
                movimientos.addAll(movimientoRepository.findDeCaja(id));
            } else {
                saldo = saldo.add(saldo(movimientoRepository.sumarPorTipoAntesDe(id, mes.atDay(1))));
                movimientos.addAll(movimientoRepository.findDeCajaEntre(id, mes.atDay(1), mes.atEndOfMonth()));
            }
        }
        // Varias cajas: se ordenan juntas por fecha e id (con una sola caja ya vienen así)
        movimientos.sort(Comparator.comparing(CajaMovimiento::getFecha).thenComparing(CajaMovimiento::getId));
        BigDecimal saldoInicial = saldo;

        // Ingresos por pago: los hizo el admin que registró el pago (pagos.registrado_por),
        // aunque el movimiento no tenga usuario_id (ej: cargados a mano en la base)
        Map<Integer, String> registradorDePago = new HashMap<>();
        List<Integer> pagoIds = movimientos.stream().map(CajaMovimiento::getPagoId).filter(id -> id != null).toList();
        if (!pagoIds.isEmpty()) {
            for (Object[] fila : pagoRepository.findNombreRegistradorDe(pagoIds)) {
                registradorDePago.put((Integer) fila[0], (String) fila[1]);
            }
        }

        List<MovimientoCajaResponse> filas = new ArrayList<>();
        for (CajaMovimiento m : movimientos) {
            saldo = m.getTipo().suma() ? saldo.add(m.getMonto()) : saldo.subtract(m.getMonto());
            Caja caja = cajasPorId.get(m.getCaja().getId());
            filas.add(new MovimientoCajaResponse(m.getId(), m.getFecha(), m.getTipo(), m.getDescripcion(),
                    m.getMonto(), saldo, hechoPor(m, registradorDePago),
                    m.getTipo() == TipoMovimientoCaja.RETIRO, caja.getId(), caja.getRed().getNombre()));
        }
        Collections.reverse(filas);
        return new HistorialCajaResponse(mes == null ? null : mes.toString(), configuracionService.moneda(),
                saldoInicial, filas);
    }

    // null = automático (solo el descuento de Starlink)
    private static String hechoPor(CajaMovimiento m, Map<Integer, String> registradorDePago) {
        if (m.getPagoId() != null && registradorDePago.containsKey(m.getPagoId())) {
            return registradorDePago.get(m.getPagoId());
        }
        return m.getUsuario() == null ? null : m.getUsuario().getNombreMostrar();
    }

    // ---------- Retiros ----------

    @Transactional
    public CajaDetalleResponse registrarRetiro(Integer cajaId, RetiroCajaRequest request, String usernameAdmin) {
        Caja caja = buscarCajaVisible(cajaId);
        Usuario admin = usuarioRepository.findByUsername(usernameAdmin)
                .orElseThrow(CredencialesInvalidasException::new);
        LocalDate fecha = request.fecha() == null ? hoy() : request.fecha();
        if (fecha.isAfter(hoy())) {
            throw new ReglaNegocioException("La fecha del retiro no puede ser futura.");
        }

        CajaMovimiento retiro = new CajaMovimiento();
        retiro.setCaja(caja);
        retiro.setTipo(TipoMovimientoCaja.RETIRO);
        retiro.setMonto(request.monto());
        retiro.setFecha(fecha);
        retiro.setDescripcion(request.descripcion().trim());
        retiro.setUsuario(admin);
        movimientoRepository.save(retiro);
        return detalle(cajaId);
    }

    // Solo los retiros se pueden eliminar (por si hubo un error al registrarlo)
    @Transactional
    public void eliminarRetiro(Integer cajaId, Integer movimientoId) {
        buscarCajaVisible(cajaId);
        CajaMovimiento movimiento = movimientoRepository.findByIdAndCajaId(movimientoId, cajaId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe ese movimiento en esta caja."));
        if (movimiento.getTipo() != TipoMovimientoCaja.RETIRO) {
            throw new ReglaNegocioException("Solo se pueden eliminar retiros. Los ingresos y descuentos los maneja el sistema.");
        }
        movimientoRepository.delete(movimiento);
    }

    // ---------- Configuración del descuento ----------

    @Transactional
    public CajaDetalleResponse editarDescuento(Integer cajaId, DescuentoCajaRequest request) {
        Caja caja = buscarCajaVisible(cajaId);
        if (request.activo() && request.monto().signum() == 0) {
            throw new ReglaNegocioException("Para activar el descuento, el monto debe ser mayor que 0.");
        }
        // Al reactivarlo no se cobran los meses en pausa: empieza en la próxima fecha de descuento
        if (request.activo() && !caja.getDescuentoActivo()) {
            LocalDate hoy = hoy();
            YearMonth desde = hoy.getDayOfMonth() > request.dia()
                    ? YearMonth.from(hoy).plusMonths(1)
                    : YearMonth.from(hoy);
            if (desde.atDay(1).isAfter(caja.getDescuentoDesde())) {
                caja.setDescuentoDesde(desde.atDay(1));
            }
        }
        caja.setDescuentoMonto(request.monto());
        caja.setDescuentoDia(request.dia());
        caja.setDescuentoActivo(request.activo());
        cajaRepository.save(caja);
        aplicarDescuentosPendientes(cajaId);
        return detalle(cajaId);
    }

    // ---------- Movimientos automáticos ----------

    // Se llama dentro de la transacción del pago: si falla, tampoco se guarda el pago
    @Transactional
    public void registrarIngresoDePago(Pago pago) {
        Cliente cliente = pago.getCliente();
        Red red = redDelPago(cliente, pago.getFechaPago());
        if (red == null) {
            return;
        }
        cajaRepository.findByRedId(red.getId()).ifPresent(caja -> {
            CajaMovimiento ingreso = new CajaMovimiento();
            ingreso.setCaja(caja);
            ingreso.setTipo(TipoMovimientoCaja.INGRESO_PAGO);
            ingreso.setMonto(pago.getMonto());
            ingreso.setFecha(pago.getFechaPago());
            ingreso.setDescripcion(descripcionPago(cliente));
            ingreso.setPagoId(pago.getId());
            ingreso.setUsuario(pago.getRegistradoPor());
            movimientoRepository.save(ingreso);
        });
    }

    // Starlink de la red (script 015): la caja descuenta lo que diga la red.
    // Con monto > 0 crea la caja si no existe (así aparece en el selector de Caja). Con monto 0 solo deja
    // de descontar: el saldo y el historial se conservan. El día de inicio se fija solo al crear la caja.
    @Transactional
    public void sincronizarStarlink(Red red) {
        Optional<Caja> existente = cajaRepository.findByRedId(red.getId());
        if (red.getStarlinkMonto() == null || red.getStarlinkMonto().signum() == 0) {
            existente.ifPresent(caja -> caja.setDescuentoActivo(false));
            return;
        }
        Caja caja = existente.orElseGet(() -> {
            Caja nueva = new Caja();
            nueva.setRed(red);
            nueva.setDescuentoDesde(red.getStarlinkProximoPago().withDayOfMonth(1));
            return nueva;
        });
        caja.setDescuentoMonto(red.getStarlinkMonto());
        caja.setDescuentoDia(red.getStarlinkDiaPago());
        caja.setDescuentoActivo(true);
        Caja guardada = cajaRepository.save(caja);
        aplicarDescuentosPendientes(guardada.getId());
    }

    @Transactional
    public void eliminarIngresoDePago(Integer pagoId) {
        movimientoRepository.eliminarDePago(pagoId);
    }

    // Crea los descuentos que falten desde descuento_desde hasta hoy. Devuelve cuántos creó.
    // Si dos procesos lo hacen a la vez, la restricción UNIQUE de MySQL impide el duplicado.
    @Transactional
    public int aplicarDescuentosPendientes(Integer cajaId) {
        Caja caja = buscarCaja(cajaId);
        if (!caja.getDescuentoActivo() || caja.getDescuentoMonto().signum() <= 0) {
            return 0;
        }
        LocalDate hoy = hoy();
        int creados = 0;
        for (YearMonth mes = YearMonth.from(caja.getDescuentoDesde());
             !mes.atDay(caja.getDescuentoDia()).isAfter(hoy);
             mes = mes.plusMonths(1)) {
            if (existeDescuento(cajaId, mes)) {
                continue;
            }
            CajaMovimiento descuento = new CajaMovimiento();
            descuento.setCaja(caja);
            descuento.setTipo(TipoMovimientoCaja.DESCUENTO_MENSUAL);
            descuento.setMonto(caja.getDescuentoMonto());
            descuento.setFecha(mes.atDay(caja.getDescuentoDia()));
            descuento.setPeriodo(mes.atDay(1));
            descuento.setDescripcion(DESCRIPCION_DESCUENTO);
            movimientoRepository.save(descuento);
            creados++;
        }
        return creados;
    }

    @Transactional(readOnly = true)
    public List<Integer> idsConDescuentoActivo() {
        return cajaRepository.findIdsConDescuentoActivo();
    }

    // ---------- Utilidades ----------

    // Próximo día de descuento que todavía no se aplicó
    private LocalDate proximoDescuento(Caja caja, LocalDate hoy) {
        if (!caja.getDescuentoActivo()) {
            return null;
        }
        YearMonth mes = YearMonth.from(caja.getDescuentoDesde());
        if (mes.isBefore(YearMonth.from(hoy))) {
            mes = YearMonth.from(hoy);
        }
        if (mes.atDay(caja.getDescuentoDia()).isBefore(hoy)
                || existeDescuento(caja.getId(), mes)) {
            mes = mes.plusMonths(1);
        }
        return mes.atDay(caja.getDescuentoDia());
    }

    private boolean existeDescuento(Integer cajaId, YearMonth mes) {
        return movimientoRepository.existsByCajaIdAndTipoAndPeriodo(cajaId, TipoMovimientoCaja.DESCUENTO_MENSUAL,
                mes.atDay(1));
    }

    private Caja buscarCaja(Integer id) {
        return cajaRepository.findConRed(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe una caja con el id " + id + "."));
    }

    // Para lo que pide una persona: 403 si la caja es de una red que no tiene asignada.
    // (La tarea del descuento mensual no tiene usuario: usa buscarCaja.)
    private Caja buscarCajaVisible(Integer id) {
        Caja caja = buscarCaja(id);
        alcanceRedes.actual().verificar(caja.getRed().getId());
        return caja;
    }

    private static Map<TipoMovimientoCaja, BigDecimal> totales(List<Object[]> filas) {
        Map<TipoMovimientoCaja, BigDecimal> totales = new EnumMap<>(TipoMovimientoCaja.class);
        for (TipoMovimientoCaja tipo : TipoMovimientoCaja.values()) {
            totales.put(tipo, BigDecimal.ZERO);
        }
        for (Object[] fila : filas) {
            totales.put((TipoMovimientoCaja) fila[0], (BigDecimal) fila[1]);
        }
        return totales;
    }

    private static BigDecimal saldo(List<Object[]> filas) {
        BigDecimal saldo = BigDecimal.ZERO;
        for (Map.Entry<TipoMovimientoCaja, BigDecimal> total : totales(filas).entrySet()) {
            saldo = total.getKey().suma() ? saldo.add(total.getValue()) : saldo.subtract(total.getValue());
        }
        return saldo;
    }

    // Caja del pago: si el pago es anterior a la migración del cliente, cuenta en la red ANTERIOR.
    // Los pagos ya registrados conservan su caja (caja_movimientos.caja_id no cambia al migrar).
    // null = el cliente no está en ninguna red.
    private static Red redDelPago(Cliente cliente, LocalDate fechaPago) {
        if (cliente.getFechaMigracion() != null && fechaPago.isBefore(cliente.getFechaMigracion())) {
            return cliente.getMigradoDesdeRed();
        }
        return cliente.getRed();
    }

    // Los ingresos de antes de los abonos (script 011) conservan su texto "Pago ... (10/2026)"
    private static String descripcionPago(Cliente cliente) {
        String texto = "Abono " + cliente.getCodigo() + " - " + cliente.getNombres();
        return texto.length() > 255 ? texto.substring(0, 255) : texto;
    }

    private static YearMonth parsearMes(String texto) {
        try {
            return YearMonth.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new ReglaNegocioException("El mes \"" + texto + "\" no es válido. Usa el formato AAAA-MM (ej: 2026-10).");
        }
    }
}
