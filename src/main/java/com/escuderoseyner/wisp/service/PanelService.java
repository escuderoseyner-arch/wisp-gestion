package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.ConfiguracionResponse;
import com.escuderoseyner.wisp.dto.PanelResponse;
import com.escuderoseyner.wisp.dto.ResumenMesResponse;
import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.EstadoCliente;
import com.escuderoseyner.wisp.model.Pago;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class PanelService {

    // "Próximos a vencer": los que vencen desde hoy hasta dentro de estos días
    private static final int DIAS_PROXIMOS = 3;

    private final ClienteRepository clienteRepository;
    private final PagoRepository pagoRepository;
    private final CargoRepository cargoRepository;
    private final PagoService pagoService;
    private final ConfiguracionService configuracionService;
    private final AlcanceRedes alcanceRedes;

    public PanelService(ClienteRepository clienteRepository, PagoRepository pagoRepository,
                        CargoRepository cargoRepository, PagoService pagoService,
                        ConfiguracionService configuracionService, AlcanceRedes alcanceRedes) {
        this.clienteRepository = clienteRepository;
        this.pagoRepository = pagoRepository;
        this.cargoRepository = cargoRepository;
        this.pagoService = pagoService;
        this.configuracionService = configuracionService;
        this.alcanceRedes = alcanceRedes;
    }

    // redId null = todas las redes que puede ver el usuario. Todos los totales respetan el filtro.
    @Transactional(readOnly = true)
    public PanelResponse panel(Integer redId) {
        Alcance.FiltroRed filtro = alcanceRedes.actual().filtro(redId);
        LocalDate hoy = LocalDate.now();
        YearMonth actual = YearMonth.from(hoy);
        ConfiguracionResponse config = configuracionService.obtener();
        int tolerancia = config.diasTolerancia();

        // Resumen del mes actual (mismo cálculo que la pantalla de pagos)
        ResumenMesResponse mes = pagoService.resumenFiltrado(actual, filtro);

        List<Cliente> vigentes = clienteRepository.buscar(ClienteService.VIGENTES, null, null).stream()
                .filter(filtro::incluye)
                .sorted(ClienteService.POR_CODIGO)
                .toList();
        int activos = (int) vigentes.stream().filter(c -> c.getEstado() == EstadoCliente.ACTIVO).count();

        // Cargos con lo que falta pagar de cada cliente, en una sola consulta
        Map<Integer, List<SaldoCargo>> cargosPorCliente = new HashMap<>();
        for (Object[] fila : cargoRepository.findSaldos()) {
            SaldoCargo s = SaldoCargo.de(fila);
            cargosPorCliente.computeIfAbsent(s.clienteId(), id -> new ArrayList<>()).add(s);
        }

        List<PanelResponse.Atrasado> atrasados = new ArrayList<>();
        List<PanelResponse.ProximoAVencer> proximos = new ArrayList<>();
        for (Cliente cliente : vigentes) {
            List<SaldoCargo> cargos = cargosPorCliente.getOrDefault(cliente.getId(), List.of()).stream()
                    .filter(s -> !s.pagado())
                    .sorted(Comparator.comparing(SaldoCargo::periodo))
                    .toList();

            // Atrasados: meses con algo pendiente que ya pasaron el día de pago + tolerancia
            List<String> vencidos = new ArrayList<>();
            BigDecimal deuda = BigDecimal.ZERO;
            LocalDate primerVencimiento = null;
            for (SaldoCargo s : cargos) {
                LocalDate vence = CalculadoraEstadoMes.vencimiento(cliente, s.periodo(), tolerancia);
                if (hoy.isAfter(vence)) {
                    if (primerVencimiento == null) {
                        primerVencimiento = vence;
                    }
                    vencidos.add(s.periodo().toString());
                    deuda = deuda.add(s.pendiente());
                }
            }
            if (!vencidos.isEmpty()) {
                atrasados.add(new PanelResponse.Atrasado(cliente.getId(), cliente.getCodigo(), cliente.getNombres(),
                        cliente.getZona(), cliente.getCelular(), vencidos, deuda,
                        ChronoUnit.DAYS.between(primerVencimiento, hoy)));
            }

            // Próximos a vencer: este mes o el siguiente (con tolerancia, el plazo puede caer el mes que viene)
            for (SaldoCargo s : cargos) {
                if (!s.periodo().equals(actual) && !s.periodo().equals(actual.plusMonths(1))) {
                    continue;
                }
                LocalDate vence = CalculadoraEstadoMes.vencimiento(cliente, s.periodo(), tolerancia);
                long dias = ChronoUnit.DAYS.between(hoy, vence);
                if (dias >= 0 && dias <= DIAS_PROXIMOS) {
                    proximos.add(new PanelResponse.ProximoAVencer(cliente.getId(), cliente.getCodigo(),
                            cliente.getNombres(), cliente.getZona(), cliente.getCelular(), s.periodo().toString(),
                            vence, dias, s.pendiente()));
                }
            }
        }
        atrasados.sort(Comparator.comparingLong(PanelResponse.Atrasado::diasAtraso).reversed()
                .thenComparing(PanelResponse.Atrasado::deuda, Comparator.reverseOrder()));
        proximos.sort(Comparator.comparing(PanelResponse.ProximoAVencer::vence));

        // Pagos recibidos esta semana (de lunes a domingo)
        LocalDate lunes = hoy.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate domingo = lunes.plusDays(6);
        List<PanelResponse.PagoDeLaSemana> semana = pagoRepository.findRecibidosEntre(lunes, domingo).stream()
                .filter(p -> filtro.incluye(p.getCliente()))
                .map(this::aPagoDeLaSemana)
                .toList();
        BigDecimal totalSemana = semana.stream()
                .map(PanelResponse.PagoDeLaSemana::monto)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        return new PanelResponse(mes.moneda(), mes.periodo(), mes.esperado(), mes.cobrado(), mes.pendiente(),
                activos, vigentes.size() - activos, atrasados, proximos, DIAS_PROXIMOS,
                lunes, domingo, semana, totalSemana, config.plantillaRecordatorio(), config.codigoPais());
    }

    private PanelResponse.PagoDeLaSemana aPagoDeLaSemana(Pago p) {
        Cliente c = p.getCliente();
        return new PanelResponse.PagoDeLaSemana(p.getId(), c.getId(), c.getCodigo(), c.getNombres(),
                p.getMonto(), p.getFechaPago(), p.getMetodo());
    }
}
