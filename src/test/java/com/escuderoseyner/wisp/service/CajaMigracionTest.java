package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Caja;
import com.escuderoseyner.wisp.model.CajaMovimiento;
import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.Pago;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// Un cliente migrado de Shiaunto a Porvenir el 10/12: sus pagos anteriores van a la caja de Shiaunto.
@ExtendWith(MockitoExtension.class)
class CajaMigracionTest {

    @Mock private CajaRepository cajaRepository;
    @Mock private CajaMovimientoRepository movimientoRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private PagoRepository pagoRepository;
    @Mock private ConfiguracionService configuracionService;
    @Mock private AlcanceRedes alcanceRedes;

    private CajaService servicio;

    private final Red shiaunto = red(1, "Shiaunto");
    private final Red porvenir = red(2, "Porvenir");
    private final Caja cajaShiaunto = caja(10, shiaunto);
    private final Caja cajaPorvenir = caja(20, porvenir);
    private final LocalDate migracion = LocalDate.of(2026, 12, 10);

    @BeforeEach
    void preparar() {
        servicio = new CajaService(cajaRepository, movimientoRepository, usuarioRepository, pagoRepository,
                configuracionService, alcanceRedes);
    }

    @Test
    @DisplayName("Pago de antes de la migración cuenta en la caja de la red anterior")
    void pagoAnteriorVaAlaCajaVieja() {
        Pago pago = pago(cliente(porvenir, shiaunto, migracion), LocalDate.of(2026, 12, 1));
        when(cajaRepository.findByRedId(1)).thenReturn(Optional.of(cajaShiaunto));

        servicio.registrarIngresoDePago(pago);

        assertThat(cajaDelIngresoGuardado()).isSameAs(cajaShiaunto);
    }

    @Test
    @DisplayName("Pago del día de la migración y posterior cuenta en la caja de la red nueva")
    void pagoPosteriorVaAlaCajaNueva() {
        Pago pago = pago(cliente(porvenir, shiaunto, migracion), migracion);
        when(cajaRepository.findByRedId(2)).thenReturn(Optional.of(cajaPorvenir));

        servicio.registrarIngresoDePago(pago);

        assertThat(cajaDelIngresoGuardado()).isSameAs(cajaPorvenir);
    }

    @Test
    @DisplayName("Cliente que nunca migró cuenta en su red actual")
    void sinMigracionVaAlaRedActual() {
        Pago pago = pago(cliente(shiaunto, null, null), LocalDate.of(2026, 11, 1));
        when(cajaRepository.findByRedId(1)).thenReturn(Optional.of(cajaShiaunto));

        servicio.registrarIngresoDePago(pago);

        assertThat(cajaDelIngresoGuardado()).isSameAs(cajaShiaunto);
    }

    private Caja cajaDelIngresoGuardado() {
        ArgumentCaptor<CajaMovimiento> captor = ArgumentCaptor.forClass(CajaMovimiento.class);
        verify(movimientoRepository).save(captor.capture());
        return captor.getValue().getCaja();
    }

    private static Red red(Integer id, String nombre) {
        Red red = new Red();
        red.setId(id);
        red.setNombre(nombre);
        return red;
    }

    private static Caja caja(Integer id, Red red) {
        Caja caja = new Caja();
        caja.setId(id);
        caja.setRed(red);
        return caja;
    }

    private static Cliente cliente(Red redActual, Red redAnterior, LocalDate fechaMigracion) {
        Cliente cliente = new Cliente();
        cliente.setId(7);
        cliente.setCodigo("PVC-02");
        cliente.setNombres("Cliente de prueba");
        cliente.setRed(redActual);
        cliente.setMigradoDesdeRed(redAnterior);
        cliente.setMigradoDesdeCodigo(redAnterior == null ? null : "C-15");
        cliente.setFechaMigracion(fechaMigracion);
        return cliente;
    }

    private static Pago pago(Cliente cliente, LocalDate fechaPago) {
        Pago pago = new Pago();
        pago.setId(99);
        pago.setCliente(cliente);
        pago.setMonto(new BigDecimal("60.00"));
        pago.setFechaPago(fechaPago);
        return pago;
    }
}
