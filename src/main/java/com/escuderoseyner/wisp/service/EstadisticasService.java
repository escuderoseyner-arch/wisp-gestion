package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.EstadisticasResponse;
import com.escuderoseyner.wisp.dto.ResumenMesResponse;
import com.escuderoseyner.wisp.model.Cliente;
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
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

// Panel de estadísticas de cobranza. Los totales salen del mismo cálculo de la pantalla de Pagos;
// el conteo de al día y atrasados, de la regla del panel de inicio (ver EstadisticasCobranza).
@Service
public class EstadisticasService {

    // Cuántos deudores muestra el tablero
    private static final int TOP_DEUDORES = 5;
    // Ventana de la tendencia y de los irregulares: 6 meses hasta el mes pedido
    private static final int MESES_VENTANA = 6;
    // Un cliente es "irregular" si pagó tarde al menos esta cantidad de meses dentro de la ventana
    private static final int MINIMO_PAGOS_TARDE = 2;

    private final PagoService pagoService;
    private final ClienteRepository clienteRepository;
    private final CargoRepository cargoRepository;
    private final PagoRepository pagoRepository;
    private final PagoAplicacionRepository aplicacionRepository;
    private final RedRepository redRepository;
    private final ConfiguracionService configuracionService;
    private final AlcanceRedes alcanceRedes;

    public EstadisticasService(PagoService pagoService, ClienteRepository clienteRepository,
                               CargoRepository cargoRepository, PagoRepository pagoRepository,
                               PagoAplicacionRepository aplicacionRepository, RedRepository redRepository,
                               ConfiguracionService configuracionService, AlcanceRedes alcanceRedes) {
        this.pagoService = pagoService;
        this.clienteRepository = clienteRepository;
        this.cargoRepository = cargoRepository;
        this.pagoRepository = pagoRepository;
        this.aplicacionRepository = aplicacionRepository;
        this.redRepository = redRepository;
        this.configuracionService = configuracionService;
        this.alcanceRedes = alcanceRedes;
    }

    // mes "2026-10" (vacío = mes actual). redId null = todas las redes; con redId, solo esa red.
    @Transactional(readOnly = true)
    public EstadisticasResponse estadisticas(String mesTexto, Integer redId) {
        YearMonth mes = mesTexto == null || mesTexto.isBlank() ? YearMonth.now() : parsearMes(mesTexto);
        Alcance alcance = alcanceRedes.actual();
        String moneda = configuracionService.moneda();
        int tolerancia = configuracionService.diasTolerancia();
        LocalDate hoy = LocalDate.now();

        // Las redes que puede ver el usuario. Cuypirmarca (y cualquier red sin caja_combinada) NO entra
        // en "Todas las redes": solo se ve cuando se elige sola. Si ninguna está marcada, suma todas.
        List<Red> visibles = redRepository.findAllByOrderByNombreAsc().stream()
                .filter(r -> alcance.puedeVer(r.getId()))
                .toList();
        List<Red> combinables = visibles.stream()
                .filter(r -> Boolean.TRUE.equals(r.getCajaCombinada()))
                .toList();

        Alcance.FiltroRed filtro;
        List<Red> mostrar;
        if (redId != null) {
            filtro = alcance.filtro(redId); // 403 si la red no es suya
            mostrar = visibles.stream().filter(r -> r.getId().equals(redId)).toList();
        } else if (combinables.isEmpty()) {
            filtro = alcance.filtro(null);
            mostrar = visibles;
        } else {
            filtro = new Alcance.FiltroRed(false, combinables.stream().map(Red::getId).collect(Collectors.toSet()));
            mostrar = combinables;
        }

        EstadisticasResponse.Indicadores total = calcular(mes, filtro);
        List<EstadisticasResponse.RedEstadistica> redes = new ArrayList<>();
        for (Red red : mostrar) {
            redes.add(new EstadisticasResponse.RedEstadistica(red.getId(), red.getNombre(),
                    calcular(mes, new Alcance.FiltroRed(false, Set.of(red.getId())))));
        }
        // "Shiaunto + Porvenir": el texto que muestra la pantalla para "Todas las redes". Vacío = ninguna marcada
        String redesTodas = combinables.stream().map(Red::getNombre).collect(Collectors.joining(" + "));

        List<EstadisticasCobranza.Grupo> grupos = gruposDe(filtro);
        EstadisticasCobranza.Clientes clientes = EstadisticasCobranza.clientes(grupos, mes, hoy, tolerancia);
        List<EstadisticasResponse.ClienteConDeuda> topDeudores = clientes.deudores().stream()
                .limit(TOP_DEUDORES)
                .map(EstadisticasService::aDeudor)
                .toList();

        return new EstadisticasResponse(mes.toString(), moneda, total, redes, redesTodas,
                cobradoPorDia(mes, filtro),
                topDeudores,
                irregulares(mes, grupos, tolerancia),
                clientesPorPlan(grupos),
                tendencia(mes, filtro));
    }

    private EstadisticasResponse.Indicadores calcular(YearMonth mes, Alcance.FiltroRed filtro) {
        ResumenMesResponse resumen = pagoService.resumenFiltrado(mes, filtro);
        EstadisticasCobranza.Clientes clientes = EstadisticasCobranza.clientes(gruposDe(filtro), mes, LocalDate.now(),
                configuracionService.diasTolerancia());

        EstadisticasResponse.ClienteConDeuda mayor = clientes.mayorDeuda() == null ? null : aDeudor(clientes.mayorDeuda());
        return new EstadisticasResponse.Indicadores(resumen.esperado(), resumen.cobrado(), resumen.pendiente(),
                EstadisticasCobranza.porcentajeCobranza(resumen.esperado(), resumen.pendiente()),
                clientes.alDia(), clientes.atrasados(), mayor);
    }

    // Clientes vigentes del filtro, con todos sus cargos
    private List<EstadisticasCobranza.Grupo> gruposDe(Alcance.FiltroRed filtro) {
        Map<Integer, List<SaldoCargo>> cargosPorCliente = cargoRepository.findSaldos().stream()
                .map(SaldoCargo::de)
                .collect(Collectors.groupingBy(SaldoCargo::clienteId));
        return clienteRepository.buscar(ClienteService.VIGENTES, null, null).stream()
                .filter(filtro::incluye)
                .map(c -> new EstadisticasCobranza.Grupo(c, cargosPorCliente.getOrDefault(c.getId(), List.of())))
                .toList();
    }

    // Abonos recibidos cada día del mes (los mismos que suma "cobrado" del total)
    private List<EstadisticasResponse.DiaCobrado> cobradoPorDia(YearMonth mes, Alcance.FiltroRed filtro) {
        Map<Integer, BigDecimal> montos = new HashMap<>();
        pagoRepository.findRecibidosEntre(mes.atDay(1), mes.atEndOfMonth()).stream()
                .filter(p -> filtro.incluye(p.getCliente()))
                .forEach(p -> montos.merge(p.getFechaPago().getDayOfMonth(), p.getMonto(), BigDecimal::add));
        return IntStream.rangeClosed(1, mes.lengthOfMonth())
                .mapToObj(dia -> new EstadisticasResponse.DiaCobrado(dia, montos.getOrDefault(dia, BigDecimal.ZERO)))
                .toList();
    }

    // Clientes que pagaron tarde al menos MINIMO_PAGOS_TARDE meses de los últimos MESES_VENTANA
    private List<EstadisticasResponse.ClienteIrregular> irregulares(YearMonth mes, List<EstadisticasCobranza.Grupo> grupos,
                                                                   int tolerancia) {
        YearMonth desde = mes.minusMonths(MESES_VENTANA - 1);
        Map<Integer, LocalDate> ultimoAbono = new HashMap<>();
        for (Object[] fila : aplicacionRepository.findUltimoAbonoPorCargoEntre(desde.atDay(1), mes.atEndOfMonth())) {
            ultimoAbono.put((Integer) fila[0], (LocalDate) fila[1]);
        }
        Map<Integer, Cliente> clientesPorId = new HashMap<>();
        grupos.forEach(g -> clientesPorId.put(g.cliente().getId(), g.cliente()));

        List<EstadisticasCobranza.CargoLiquidado> cargos = new ArrayList<>();
        for (EstadisticasCobranza.Grupo grupo : grupos) {
            for (SaldoCargo saldo : grupo.cargos()) {
                if (saldo.periodo().isBefore(desde) || saldo.periodo().isAfter(mes)) {
                    continue;
                }
                cargos.add(new EstadisticasCobranza.CargoLiquidado(clientesPorId.get(saldo.clienteId()),
                        saldo.periodo(), saldo.pagado(), ultimoAbono.get(saldo.cargoId())));
            }
        }
        return EstadisticasCobranza.irregulares(cargos, tolerancia, MINIMO_PAGOS_TARDE).stream()
                .map(i -> new EstadisticasResponse.ClienteIrregular(i.clienteId(), i.codigo(), i.nombres(),
                        i.mesesPagadosTarde()))
                .toList();
    }

    // Clientes vigentes por plan, del plan con más clientes al de menos
    private static List<EstadisticasResponse.PlanCantidad> clientesPorPlan(List<EstadisticasCobranza.Grupo> grupos) {
        Map<String, Long> porPlan = grupos.stream()
                .collect(Collectors.groupingBy(g -> g.cliente().getPlan().getNombre(), Collectors.counting()));
        return porPlan.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .map(e -> new EstadisticasResponse.PlanCantidad(e.getKey(), e.getValue().intValue()))
                .toList();
    }

    // Porcentaje de cobranza de los últimos 6 meses hasta el pedido (para ver si se cobra mejor o peor)
    private List<EstadisticasResponse.MesCobranza> tendencia(YearMonth mes, Alcance.FiltroRed filtro) {
        return IntStream.range(0, MESES_VENTANA)
                .mapToObj(i -> mes.minusMonths(MESES_VENTANA - 1 - i))
                .map(m -> {
                    ResumenMesResponse resumen = pagoService.resumenFiltrado(m, filtro);
                    return new EstadisticasResponse.MesCobranza(m.toString(),
                            EstadisticasCobranza.porcentajeCobranza(resumen.esperado(), resumen.pendiente()));
                })
                .toList();
    }

    private static EstadisticasResponse.ClienteConDeuda aDeudor(EstadisticasCobranza.ClienteConDeuda d) {
        return new EstadisticasResponse.ClienteConDeuda(d.clienteId(), d.codigo(), d.nombres(), d.deuda());
    }

    private static YearMonth parsearMes(String texto) {
        try {
            return YearMonth.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new ReglaNegocioException("El mes \"" + texto + "\" no es válido. Usa el formato AAAA-MM (ej: 2026-10).");
        }
    }
}
