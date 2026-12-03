package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.EstadisticasResponse;
import com.escuderoseyner.wisp.dto.ResumenMesResponse;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

// Panel de estadísticas de cobranza. Los totales salen del mismo cálculo de la pantalla de Pagos;
// el conteo de al día y atrasados, de la regla del panel de inicio (ver EstadisticasCobranza).
@Service
public class EstadisticasService {

    private final PagoService pagoService;
    private final ClienteRepository clienteRepository;
    private final CargoRepository cargoRepository;
    private final RedRepository redRepository;
    private final ConfiguracionService configuracionService;
    private final AlcanceRedes alcanceRedes;

    public EstadisticasService(PagoService pagoService, ClienteRepository clienteRepository,
                               CargoRepository cargoRepository, RedRepository redRepository,
                               ConfiguracionService configuracionService, AlcanceRedes alcanceRedes) {
        this.pagoService = pagoService;
        this.clienteRepository = clienteRepository;
        this.cargoRepository = cargoRepository;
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

        EstadisticasResponse.Indicadores total = calcular(mes, alcance.filtro(redId));
        List<EstadisticasResponse.RedEstadistica> redes = new ArrayList<>();
        for (Red red : redRepository.findAllByOrderByNombreAsc()) {
            if ((redId != null && !red.getId().equals(redId)) || !alcance.puedeVer(red.getId())) {
                continue;
            }
            redes.add(new EstadisticasResponse.RedEstadistica(red.getId(), red.getNombre(),
                    calcular(mes, new Alcance.FiltroRed(false, Set.of(red.getId())))));
        }
        return new EstadisticasResponse(mes.toString(), moneda, total, redes);
    }

    private EstadisticasResponse.Indicadores calcular(YearMonth mes, Alcance.FiltroRed filtro) {
        ResumenMesResponse resumen = pagoService.resumenFiltrado(mes, filtro);

        Map<Integer, List<SaldoCargo>> cargosPorCliente = cargoRepository.findSaldos().stream()
                .map(SaldoCargo::de)
                .collect(Collectors.groupingBy(SaldoCargo::clienteId));
        List<EstadisticasCobranza.Grupo> grupos = clienteRepository.buscar(ClienteService.VIGENTES, null, null).stream()
                .filter(filtro::incluye)
                .map(c -> new EstadisticasCobranza.Grupo(c, cargosPorCliente.getOrDefault(c.getId(), List.of())))
                .toList();
        EstadisticasCobranza.Clientes clientes = EstadisticasCobranza.clientes(grupos, mes, LocalDate.now(),
                configuracionService.diasTolerancia());

        EstadisticasResponse.ClienteConDeuda mayor = clientes.mayorDeuda() == null ? null
                : new EstadisticasResponse.ClienteConDeuda(clientes.mayorDeuda().clienteId(),
                clientes.mayorDeuda().codigo(), clientes.mayorDeuda().nombres(), clientes.mayorDeuda().deuda());
        return new EstadisticasResponse.Indicadores(resumen.esperado(), resumen.cobrado(), resumen.pendiente(),
                EstadisticasCobranza.porcentajeCobranza(resumen.esperado(), resumen.pendiente()),
                clientes.alDia(), clientes.atrasados(), mayor);
    }

    private static YearMonth parsearMes(String texto) {
        try {
            return YearMonth.parse(texto.trim());
        } catch (DateTimeParseException e) {
            throw new ReglaNegocioException("El mes \"" + texto + "\" no es válido. Usa el formato AAAA-MM (ej: 2026-10).");
        }
    }
}
