package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.RegistrarRenovacionStarlinkRequest;
import com.escuderoseyner.wisp.dto.RenovacionStarlinkResponse;
import com.escuderoseyner.wisp.model.Caja;
import com.escuderoseyner.wisp.model.CajaMovimiento;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.model.StarlinkRenovacion;
import com.escuderoseyner.wisp.model.TipoMovimientoCaja;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.repository.CajaMovimientoRepository;
import com.escuderoseyner.wisp.repository.CajaRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.repository.StarlinkRenovacionRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// El pago del Starlink reemplaza al descuento automático del mes (script 016)
@ExtendWith(MockitoExtension.class)
class StarlinkRenovacionServiceTest {

    @Mock private StarlinkRenovacionRepository renovacionRepository;
    @Mock private RedRepository redRepository;
    @Mock private CajaRepository cajaRepository;
    @Mock private CajaMovimientoRepository movimientoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private CajaService cajaService;
    @Mock private AlcanceRedes alcanceRedes;

    private StarlinkRenovacionService servicio;
    private Red red;
    private Caja caja;
    private Usuario admin;

    private static final LocalDate DICIEMBRE = LocalDate.of(2026, 12, 1);

    @BeforeEach
    void preparar() {
        servicio = new StarlinkRenovacionService(renovacionRepository, redRepository, cajaRepository,
                movimientoRepository, usuarioRepository, cajaService, alcanceRedes);
        // lenient: cada prueba usa solo una parte de estos datos
        lenient().when(alcanceRedes.actual()).thenReturn(Alcance.admin());

        red = new Red();
        red.setId(3);
        red.setNombre("Porvenir");
        caja = new Caja();
        caja.setId(10);
        caja.setRed(red);
        admin = new Usuario();
        admin.setUsername("admin");
        admin.setNombreMostrar("Administrador");
        lenient().when(redRepository.findById(3)).thenReturn(Optional.of(red));
        lenient().when(usuarioRepository.findByUsername("admin")).thenReturn(Optional.of(admin));
        lenient().when(cajaRepository.findByRedId(3)).thenReturn(Optional.of(caja));
        lenient().when(renovacionRepository.findByRedIdAndPeriodo(3, DICIEMBRE)).thenReturn(Optional.empty());
        lenient().when(renovacionRepository.save(any(StarlinkRenovacion.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("Si el mes ya tenía descuento automático, el pago lo corrige: no crea un segundo gasto")
    void reemplazaElDescuentoAutomatico() {
        CajaMovimiento automatico = new CajaMovimiento();
        automatico.setCaja(caja);
        automatico.setTipo(TipoMovimientoCaja.DESCUENTO_MENSUAL);
        automatico.setPeriodo(DICIEMBRE);
        automatico.setMonto(new BigDecimal("180.00"));
        automatico.setFecha(LocalDate.of(2026, 12, 27));
        when(movimientoRepository.findFirstByCajaIdAndTipoAndPeriodo(10, TipoMovimientoCaja.DESCUENTO_MENSUAL, DICIEMBRE))
                .thenReturn(Optional.of(automatico));

        RenovacionStarlinkResponse r = servicio.registrar(3,
                new RegistrarRenovacionStarlinkRequest("2026-12", LocalDate.of(2026, 12, 2), new BigDecimal("175.50")),
                "admin");

        // Se corrigió el mismo movimiento (monto y fecha reales)
        assertThat(automatico.getMonto()).isEqualByComparingTo("175.50");
        assertThat(automatico.getFecha()).isEqualTo(LocalDate.of(2026, 12, 2));
        assertThat(automatico.getDescripcion()).startsWith("Renovación Starlink");
        assertThat(automatico.getUsuario()).isSameAs(admin);
        verify(movimientoRepository).save(automatico);
        assertThat(r.periodo()).isEqualTo("2026-12");
        assertThat(r.monto()).isEqualByComparingTo("175.50");
        assertThat(r.registradoPor()).isEqualTo("Administrador");
    }

    @Test
    @DisplayName("Si el mes no tenía descuento, crea el gasto de ese mes con el monto pagado")
    void creaElGastoSiNoHabiaDescuento() {
        when(movimientoRepository.findFirstByCajaIdAndTipoAndPeriodo(10, TipoMovimientoCaja.DESCUENTO_MENSUAL, DICIEMBRE))
                .thenReturn(Optional.empty());

        servicio.registrar(3,
                new RegistrarRenovacionStarlinkRequest("2026-12", LocalDate.of(2026, 12, 2), new BigDecimal("175.50")),
                "admin");

        ArgumentCaptor<CajaMovimiento> captor = ArgumentCaptor.forClass(CajaMovimiento.class);
        verify(movimientoRepository).save(captor.capture());
        CajaMovimiento gasto = captor.getValue();
        assertThat(gasto.getCaja()).isSameAs(caja);
        assertThat(gasto.getTipo()).isEqualTo(TipoMovimientoCaja.DESCUENTO_MENSUAL);
        assertThat(gasto.getPeriodo()).isEqualTo(DICIEMBRE);
        assertThat(gasto.getMonto()).isEqualByComparingTo("175.50");
    }

    @Test
    @DisplayName("Una fecha de pago en el futuro se rechaza")
    void fechaFutura() {
        assertThatThrownBy(() -> servicio.registrar(3,
                new RegistrarRenovacionStarlinkRequest("2026-12", LocalDate.now().plusDays(5), new BigDecimal("10")),
                "admin"))
                .isInstanceOf(ReglaNegocioException.class)
                .hasMessageContaining("no puede ser futura");
        verify(movimientoRepository, never()).save(any());
    }

    @Test
    @DisplayName("El mes debe tener el formato AAAA-MM")
    void mesInvalido() {
        assertThatThrownBy(() -> StarlinkRenovacionService.parsearPeriodo("12/2026"))
                .isInstanceOf(ReglaNegocioException.class)
                .hasMessageContaining("AAAA-MM");
    }

    @Test
    @DisplayName("Al borrar un pago, su gasto se va y el descuento automático vuelve a aplicarse")
    void eliminarRestauraElAutomatico() {
        StarlinkRenovacion renovacion = new StarlinkRenovacion();
        renovacion.setId(7);
        renovacion.setRed(red);
        renovacion.setPeriodo(DICIEMBRE);
        renovacion.setMonto(new BigDecimal("175.50"));
        renovacion.setFecha(LocalDate.of(2026, 12, 2));
        renovacion.setRegistradoPor(admin);
        when(renovacionRepository.findByIdAndRedId(7, 3)).thenReturn(Optional.of(renovacion));
        CajaMovimiento gasto = new CajaMovimiento();
        gasto.setCaja(caja);
        when(movimientoRepository.findFirstByCajaIdAndTipoAndPeriodo(10, TipoMovimientoCaja.DESCUENTO_MENSUAL, DICIEMBRE))
                .thenReturn(Optional.of(gasto));

        servicio.eliminar(3, 7);

        verify(movimientoRepository).delete(gasto);
        verify(renovacionRepository).delete(renovacion);
        verify(cajaService).aplicarDescuentosPendientes(10);
    }
}
