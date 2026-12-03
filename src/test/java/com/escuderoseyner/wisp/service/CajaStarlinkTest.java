package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Caja;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.repository.CajaMovimientoRepository;
import com.escuderoseyner.wisp.repository.CajaRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

// La caja de una red sigue los datos de Starlink de la red (script 015)
@ExtendWith(MockitoExtension.class)
class CajaStarlinkTest {

    @Mock private CajaRepository cajaRepository;
    @Mock private CajaMovimientoRepository movimientoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private PagoRepository pagoRepository;
    @Mock private ConfiguracionService configuracionService;
    @Mock private AlcanceRedes alcanceRedes;

    private CajaService servicio;

    @BeforeEach
    void preparar() {
        servicio = new CajaService(cajaRepository, movimientoRepository, usuarioRepository, pagoRepository,
                configuracionService, alcanceRedes);
    }

    private static Red red(BigDecimal monto, Integer dia, LocalDate proximo) {
        Red red = new Red();
        red.setId(3);
        red.setNombre("Porvenir");
        red.setStarlinkMonto(monto);
        red.setStarlinkDiaPago(dia);
        red.setStarlinkProximoPago(proximo);
        return red;
    }

    @Test
    @DisplayName("Red con Starlink nueva: crea su caja con el descuento y el inicio del mes del próximo pago")
    void creaLaCajaSiNoExiste() {
        Red red = red(new BigDecimal("180.00"), 27, LocalDate.of(2026, 12, 27));
        when(cajaRepository.findByRedId(3)).thenReturn(Optional.empty());
        when(cajaRepository.save(any(Caja.class))).thenAnswer(inv -> {
            Caja c = inv.getArgument(0);
            c.setId(10);
            return c;
        });
        when(cajaRepository.findConRed(10)).thenAnswer(inv -> Optional.of(caja(10, red)));

        servicio.sincronizarStarlink(red);

        ArgumentCaptorHolder.assertCaja(cajaRepository, new BigDecimal("180.00"), 27, true,
                LocalDate.of(2026, 12, 1));
    }

    @Test
    @DisplayName("Caja existente: actualiza monto y día, pero conserva el inicio del descuento")
    void actualizaSinMoverElInicio() {
        Caja existente = caja(10, red(new BigDecimal("150.00"), 5, null));
        existente.setDescuentoDesde(LocalDate.of(2026, 10, 1));
        existente.setDescuentoActivo(false);
        when(cajaRepository.findByRedId(3)).thenReturn(Optional.of(existente));
        when(cajaRepository.save(any(Caja.class))).thenAnswer(inv -> inv.getArgument(0));
        when(cajaRepository.findConRed(10)).thenReturn(Optional.of(existente));

        servicio.sincronizarStarlink(red(new BigDecimal("180.00"), 27, LocalDate.of(2026, 12, 27)));

        assertThat(existente.getDescuentoMonto()).isEqualByComparingTo("180.00");
        assertThat(existente.getDescuentoDia()).isEqualTo(27);
        assertThat(existente.getDescuentoActivo()).isTrue();
        assertThat(existente.getDescuentoDesde()).isEqualTo(LocalDate.of(2026, 10, 1));
    }

    @Test
    @DisplayName("Red sin Starlink (monto 0): la caja deja de descontar y conserva su saldo")
    void sinStarlinkPausaElDescuento() {
        Caja existente = caja(10, red(new BigDecimal("180.00"), 27, LocalDate.of(2026, 12, 27)));
        existente.setDescuentoMonto(new BigDecimal("180.00"));
        existente.setDescuentoDia(27);
        existente.setDescuentoActivo(true);
        when(cajaRepository.findByRedId(3)).thenReturn(Optional.of(existente));

        servicio.sincronizarStarlink(red(BigDecimal.ZERO, null, null));

        assertThat(existente.getDescuentoActivo()).isFalse();
        assertThat(existente.getDescuentoMonto()).isEqualByComparingTo("180.00");
    }

    private static Caja caja(Integer id, Red red) {
        Caja caja = new Caja();
        caja.setId(id);
        caja.setRed(red);
        caja.setDescuentoDesde(LocalDate.of(2026, 12, 1));
        return caja;
    }

    // Comprueba la caja que se guardó (la última que pasó por save)
    private static final class ArgumentCaptorHolder {
        static void assertCaja(CajaRepository repo, BigDecimal monto, int dia, boolean activo, LocalDate desde) {
            org.mockito.ArgumentCaptor<Caja> captor = org.mockito.ArgumentCaptor.forClass(Caja.class);
            org.mockito.Mockito.verify(repo, org.mockito.Mockito.atLeastOnce()).save(captor.capture());
            Caja guardada = captor.getValue();
            assertThat(guardada.getDescuentoMonto()).isEqualByComparingTo(monto);
            assertThat(guardada.getDescuentoDia()).isEqualTo(dia);
            assertThat(guardada.getDescuentoActivo()).isEqualTo(activo);
            assertThat(guardada.getDescuentoDesde()).isEqualTo(desde);
        }
    }
}
