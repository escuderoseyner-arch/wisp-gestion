package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.EstadoCliente;
import com.escuderoseyner.wisp.model.Pago;
import com.escuderoseyner.wisp.model.PagoAplicacion;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.PagoAplicacionRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.Year;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

// Excel de pagos de un año (pantalla Pagos). Solo lee: no crea cargos ni aplica saldos.
// Usa los cargos y abonos (script 011), no el campo viejo pagos.periodo.
@Service
public class ReportePagosService {

    private static final int ANIO_MINIMO = 2000;
    private static final int ANIO_MAXIMO = 2100;

    private final ClienteRepository clienteRepository;
    private final CargoRepository cargoRepository;
    private final PagoRepository pagoRepository;
    private final PagoAplicacionRepository aplicacionRepository;
    private final RedRepository redRepository;
    private final ConfiguracionService configuracionService;
    private final AlcanceRedes alcanceRedes;

    public ReportePagosService(ClienteRepository clienteRepository, CargoRepository cargoRepository,
                               PagoRepository pagoRepository, PagoAplicacionRepository aplicacionRepository,
                               RedRepository redRepository, ConfiguracionService configuracionService,
                               AlcanceRedes alcanceRedes) {
        this.clienteRepository = clienteRepository;
        this.cargoRepository = cargoRepository;
        this.pagoRepository = pagoRepository;
        this.aplicacionRepository = aplicacionRepository;
        this.redRepository = redRepository;
        this.configuracionService = configuracionService;
        this.alcanceRedes = alcanceRedes;
    }

    public record ArchivoExcel(String nombre, byte[] contenido) {
    }

    // redId null = todas las redes que puede ver el usuario. Una red que el OPERADOR no tiene = 403.
    // Sin año: el actual. mesDetalle (AAAA-MM) es el mes de la hoja 2; sin él, el mes actual.
    @Transactional(readOnly = true)
    public ArchivoExcel generar(Integer anioPedido, String mesDetalle, Integer redId) {
        int anio = anioPedido == null ? Year.now().getValue() : anioPedido;
        if (anio < ANIO_MINIMO || anio > ANIO_MAXIMO) {
            throw new ReglaNegocioException("El año debe estar entre " + ANIO_MINIMO + " y " + ANIO_MAXIMO + ".");
        }
        YearMonth mes = parsearMes(mesDetalle);
        Alcance.FiltroRed filtro = alcanceRedes.actual().filtro(redId); // primero el permiso
        String nombreRed = nombreRed(redId, filtro);

        ExcelPagos.Datos datos = new ExcelPagos.Datos(anio, configuracionService.moneda(), nombreRed, mes,
                filasAnuales(anio, filtro), recibidoPorMes(anio, filtro), detalle(mes, filtro));
        return new ArchivoExcel(nombreArchivo(nombreRed, anio), ExcelPagos.generar(datos));
    }

    // ---------- Hoja 1: un año ----------

    private List<ExcelPagos.FilaAnual> filasAnuales(int anio, Alcance.FiltroRed filtro) {
        LocalDate enero = LocalDate.of(anio, 1, 1);
        LocalDate diciembre = LocalDate.of(anio, 12, 1);

        Map<Integer, Map<Integer, ExcelPagos.CeldaMes>> mesesPorCliente = new HashMap<>();
        for (Object[] fila : cargoRepository.findSaldosEntre(enero, diciembre)) {
            SaldoCargo s = SaldoCargo.de(fila);
            mesesPorCliente.computeIfAbsent(s.clienteId(), id -> new HashMap<>())
                    .put(s.periodo().getMonthValue(), new ExcelPagos.CeldaMes(s.total(), s.abonado(), s.pendiente()));
        }

        return clienteRepository.findConCargoEntre(enero, diciembre).stream()
                .filter(filtro::incluye)
                .sorted(RETIRADOS_AL_FINAL)
                .map(c -> new ExcelPagos.FilaAnual(c.getCodigo(), c.getNombres(), nombreRed(c),
                        c.getPlan().getNombre(), c.getPlan().getPrecio(), c.getDiaPago(), esRetirado(c),
                        mesesPorCliente.getOrDefault(c.getId(), Map.of())))
                .toList();
    }

    // Abonos recibidos cada mes del año, sin importar a qué mes se aplicaron (cuadra con la Caja)
    private Map<Integer, BigDecimal> recibidoPorMes(int anio, Alcance.FiltroRed filtro) {
        return pagoRepository.findRecibidosEntre(LocalDate.of(anio, 1, 1), LocalDate.of(anio, 12, 31)).stream()
                .filter(p -> filtro.incluye(p.getCliente()))
                .collect(Collectors.groupingBy(p -> p.getFechaPago().getMonthValue(),
                        Collectors.reducing(BigDecimal.ZERO, Pago::getMonto, BigDecimal::add)));
    }

    // ---------- Hoja 2: un mes ----------

    private List<ExcelPagos.FilaDetalle> detalle(YearMonth mes, Alcance.FiltroRed filtro) {
        LocalDate inicio = mes.atDay(1);
        int tolerancia = configuracionService.diasTolerancia();
        LocalDate hoy = LocalDate.now();

        Map<Integer, SaldoCargo> cargoPorCliente = cargoRepository.findSaldosDelPeriodo(inicio).stream()
                .map(SaldoCargo::de)
                .collect(Collectors.toMap(SaldoCargo::clienteId, Function.identity()));

        // El último abono que cubrió algo de ese mes (por fecha; si empatan, el registrado después)
        Map<Integer, Pago> ultimoAbono = aplicacionRepository.findDelPeriodo(inicio).stream()
                .map(PagoAplicacion::getPago)
                .collect(Collectors.toMap(p -> p.getCliente().getId(), Function.identity(),
                        (a, b) -> POR_FECHA.compare(a, b) >= 0 ? a : b));

        // Saldo a favor (hoy) = lo abonado que todavía no se aplicó a ningún mes
        Map<Integer, BigDecimal> saldoAFavor = new HashMap<>();
        pagoRepository.findTotalAbonadoPorCliente()
                .forEach(f -> saldoAFavor.merge((Integer) f[0], decimal(f[1]), BigDecimal::add));
        aplicacionRepository.findTotalAplicadoPorCliente()
                .forEach(f -> saldoAFavor.merge((Integer) f[0], decimal(f[1]).negate(), BigDecimal::add));

        return clienteRepository.findConCargoEn(inicio).stream()
                .filter(filtro::incluye)
                .filter(c -> cargoPorCliente.containsKey(c.getId()))
                .sorted(RETIRADOS_AL_FINAL)
                .map(c -> {
                    SaldoCargo s = cargoPorCliente.get(c.getId());
                    Pago ultimo = ultimoAbono.get(c.getId());
                    return new ExcelPagos.FilaDetalle(c.getCodigo(), c.getNombres(), nombreRed(c), s.total(),
                            s.abonado(), s.pendiente(), PagoService.estadoDe(c, s, tolerancia, hoy),
                            ultimo == null ? null : ultimo.getFechaPago(),
                            ultimo == null ? null : ultimo.getMetodo(),
                            saldoAFavor.getOrDefault(c.getId(), BigDecimal.ZERO).max(BigDecimal.ZERO), esRetirado(c));
                })
                .toList();
    }

    // ---------- Utilidades ----------

    private static final Comparator<Cliente> RETIRADOS_AL_FINAL =
            Comparator.comparing(ReportePagosService::esRetirado).thenComparing(ClienteService.POR_CODIGO);

    private static final Comparator<Pago> POR_FECHA =
            Comparator.comparing(Pago::getFechaPago).thenComparing(Pago::getId);

    private static boolean esRetirado(Cliente cliente) {
        return cliente.getEstado() == EstadoCliente.RETIRADO;
    }

    private static String nombreRed(Cliente cliente) {
        Red red = cliente.getRed();
        return red == null ? "Sin red" : red.getNombre();
    }

    // La red elegida; si el usuario solo ve una, esa; si no, "Todas"
    private String nombreRed(Integer redId, Alcance.FiltroRed filtro) {
        Integer unica = redId;
        if (unica == null && !filtro.todas() && filtro.redIds().size() == 1) {
            unica = filtro.redIds().iterator().next();
        }
        if (unica == null) {
            return "Todas";
        }
        return redRepository.findById(unica).map(Red::getNombre)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe una red con el id " + redId + "."));
    }

    // pagos_<red>_<año>.xlsx, sin tildes ni espacios: "Cuypirmarca Alta" -> pagos_cuypirmarca_alta_2026.xlsx
    static String nombreArchivo(String nombreRed, int anio) {
        String red = Normalizer.normalize(nombreRed, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "_")
                .replaceAll("^_+|_+$", "");
        return "pagos_" + (red.isEmpty() ? "red" : red) + "_" + anio + ".xlsx";
    }

    private static YearMonth parsearMes(String texto) {
        if (texto == null || texto.isBlank()) {
            return YearMonth.now();
        }
        try {
            return YearMonth.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new ReglaNegocioException("El mes \"" + texto + "\" no es válido. Usa el formato AAAA-MM (ej: 2026-10).");
        }
    }

    private static BigDecimal decimal(Object valor) {
        if (valor == null) {
            return BigDecimal.ZERO;
        }
        return valor instanceof BigDecimal b ? b : new BigDecimal(valor.toString());
    }
}
