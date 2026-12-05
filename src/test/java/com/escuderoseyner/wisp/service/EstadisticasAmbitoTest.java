package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.EstadisticasResponse;
import com.escuderoseyner.wisp.dto.ResumenMesResponse;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.PagoAplicacionRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// "Todas las redes" del panel de estadísticas suma solo las redes marcadas como caja combinada.
@ExtendWith(MockitoExtension.class)
class EstadisticasAmbitoTest {

    @Mock private PagoService pagoService;
    @Mock private ClienteRepository clienteRepository;
    @Mock private CargoRepository cargoRepository;
    @Mock private PagoRepository pagoRepository;
    @Mock private PagoAplicacionRepository aplicacionRepository;
    @Mock private RedRepository redRepository;
    @Mock private ConfiguracionService configuracionService;
    @Mock private AlcanceRedes alcanceRedes;

    private EstadisticasService servicio;

    private static Red red(int id, String nombre, boolean combinable) {
        Red r = new Red();
        r.setId(id);
        r.setNombre(nombre);
        r.setCajaCombinada(combinable);
        return r;
    }

    @BeforeEach
    void preparar() {
        servicio = new EstadisticasService(pagoService, clienteRepository, cargoRepository, pagoRepository,
                aplicacionRepository, redRepository, configuracionService, alcanceRedes);
        // Orden por nombre, como lo devuelve el repositorio
        when(redRepository.findAllByOrderByNombreAsc()).thenReturn(List.of(
                red(1, "Cuypirmarca", false),
                red(2, "Porvenir", true),
                red(3, "Shiaunto", true)));
        when(alcanceRedes.actual()).thenReturn(Alcance.admin());
        when(configuracionService.moneda()).thenReturn("S/");
        when(configuracionService.diasTolerancia()).thenReturn(3);
        when(clienteRepository.buscar(anyCollection(), isNull(), isNull())).thenReturn(List.of());
        when(cargoRepository.findSaldos()).thenReturn(List.of());
        when(pagoRepository.findRecibidosEntre(any(), any())).thenReturn(List.of());
        when(aplicacionRepository.findUltimoAbonoPorCargoEntre(any(), any())).thenReturn(List.of());
        when(pagoService.resumenFiltrado(any(), any())).thenReturn(
                new ResumenMesResponse("2026-12", "S/", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                        0, 0, 0, List.of()));
    }

    @Test
    @DisplayName("Todas las redes no suma ni muestra Cuypirmarca; solo las marcadas")
    void todasSoloCombinadas() {
        EstadisticasResponse r = servicio.estadisticas("2026-12", null);

        assertThat(r.redes()).extracting(EstadisticasResponse.RedEstadistica::redNombre)
                .containsExactly("Porvenir", "Shiaunto");
        assertThat(r.redesTodas()).isEqualTo("Porvenir + Shiaunto");

        // Ningún cálculo (total ni por red) incluye la red 1 (Cuypirmarca)
        ArgumentCaptor<Alcance.FiltroRed> filtros = ArgumentCaptor.forClass(Alcance.FiltroRed.class);
        verify(pagoService, org.mockito.Mockito.atLeastOnce()).resumenFiltrado(any(), filtros.capture());
        assertThat(filtros.getAllValues()).allSatisfy(f -> assertThat(f.redIds()).doesNotContain(1));
        assertThat(filtros.getAllValues()).anySatisfy(f -> assertThat(f.redIds()).isEqualTo(Set.of(2, 3)));
    }

    @Test
    @DisplayName("Cuypirmarca se ve cuando se elige sola")
    void cuypirmarcaElegidaSola() {
        EstadisticasResponse r = servicio.estadisticas("2026-12", 1);

        assertThat(r.redes()).extracting(EstadisticasResponse.RedEstadistica::redNombre)
                .containsExactly("Cuypirmarca");
        ArgumentCaptor<Alcance.FiltroRed> filtros = ArgumentCaptor.forClass(Alcance.FiltroRed.class);
        verify(pagoService, org.mockito.Mockito.atLeastOnce()).resumenFiltrado(eq(java.time.YearMonth.of(2026, 12)), filtros.capture());
        assertThat(filtros.getAllValues()).allSatisfy(f -> assertThat(f.redIds()).containsOnly(1));
    }
}
