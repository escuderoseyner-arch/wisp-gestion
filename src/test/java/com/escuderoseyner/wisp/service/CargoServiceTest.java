package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.AjusteRequest;
import com.escuderoseyner.wisp.model.Cargo;
import com.escuderoseyner.wisp.model.CargoAjuste;
import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.Pago;
import com.escuderoseyner.wisp.model.PagoAplicacion;
import com.escuderoseyner.wisp.model.Plan;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.repository.CargoAjusteRepository;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.PagoAplicacionRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CargoServiceTest {

    @Mock private CargoRepository cargoRepository;
    @Mock private CargoAjusteRepository ajusteRepository;
    @Mock private PagoAplicacionRepository aplicacionRepository;
    @Mock private PagoRepository pagoRepository;
    @Mock private ClienteRepository clienteRepository;
    @Mock private UsuarioRepository usuarioRepository;
    @Mock private AlcanceRedes alcanceRedes;

    @InjectMocks
    private CargoService servicio;

    private Cliente cliente;
    private Cargo octubre;

    @BeforeEach
    void preparar() {
        Plan plan = new Plan();
        plan.setPrecio(new BigDecimal("79.00"));
        cliente = new Cliente();
        cliente.setId(1);
        cliente.setPlan(plan);
        cliente.setFechaInicio(LocalDate.of(2026, 8, 15));
        octubre = new Cargo();
        octubre.setId(9);
        octubre.setCliente(cliente);
        octubre.setPeriodo(LocalDate.of(2026, 10, 1));
        octubre.setMonto(new BigDecimal("79.00"));

        when(alcanceRedes.actual()).thenReturn(Alcance.admin());
        when(cargoRepository.findById(9)).thenReturn(Optional.of(octubre));
        when(usuarioRepository.findByUsername("admin")).thenReturn(Optional.of(new Usuario()));
        when(pagoRepository.findDisponibleDeCliente(1)).thenReturn(List.of());
    }

    // [id, cliente, periodo, monto, ajustes, abonado] de octubre
    private void octubreCon(String ajustes, String abonado) {
        when(cargoRepository.findSaldosDeCliente(1)).thenReturn(List.<Object[]>of(new Object[]{9, 1,
                octubre.getPeriodo(), octubre.getMonto(), new BigDecimal(ajustes), new BigDecimal(abonado)}));
    }

    @Test
    @DisplayName("Ajuste: se guarda con su motivo y el admin que lo hizo")
    void guardaElAjuste() {
        octubreCon("0", "0");

        servicio.ajustar(9, new AjusteRequest(new BigDecimal("-20.00"), "  Compensación por 6 días sin servicio "), "admin");

        ArgumentCaptor<CargoAjuste> guardado = ArgumentCaptor.forClass(CargoAjuste.class);
        verify(ajusteRepository).saveAndFlush(guardado.capture());
        assertThat(guardado.getValue().getMonto()).isEqualByComparingTo("-20.00");
        assertThat(guardado.getValue().getMotivo()).isEqualTo("Compensación por 6 días sin servicio");
        assertThat(guardado.getValue().getUsuario()).isNotNull();
    }

    @Test
    @DisplayName("Ajuste: no puede descontar más de lo que debe el mes (el cargo nunca queda negativo)")
    void noDejaElMesEnNegativo() {
        octubreCon("-30.00", "0"); // ya tiene 30 de descuento: debe 49

        assertThatThrownBy(() -> servicio.ajustar(9, new AjusteRequest(new BigDecimal("-50.00"), "Error"), "admin"))
                .isInstanceOf(ReglaNegocioException.class)
                .hasMessageContaining("49.00");
        verify(ajusteRepository, never()).saveAndFlush(any());
    }

    @Test
    @DisplayName("Ajuste en un mes ya pagado: lo abonado de más vuelve a ser saldo a favor")
    void devuelveLoAbonadoDeMas() {
        octubreCon("0", "79.00");
        Pago pago = new Pago();
        pago.setId(4);
        PagoAplicacion aplicacion = new PagoAplicacion();
        aplicacion.setId(5);
        aplicacion.setPago(pago);
        aplicacion.setCargo(octubre);
        aplicacion.setMonto(new BigDecimal("79.00"));
        when(aplicacionRepository.findDeCargoMasNuevaPrimero(9)).thenReturn(List.of(aplicacion));

        servicio.ajustar(9, new AjusteRequest(new BigDecimal("-20.00"), "Días sin servicio"), "admin");

        // Octubre ahora debe 59: el abono queda aplicado por 59 y los 20 quedan a favor
        assertThat(aplicacion.getMonto()).isEqualByComparingTo("59.00");
        verify(aplicacionRepository, never()).delete(any());
    }

    @Test
    @DisplayName("Los cargos van desde el mes de inicio hasta este mes, o hasta el mes de su retiro")
    void mesesConCargo() {
        YearMonth actual = YearMonth.of(2026, 10);
        assertThat(CargoService.mesesConCargo(cliente, actual))
                .containsExactly(YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10));

        cliente.setFechaRetiro(LocalDate.of(2026, 9, 3));
        assertThat(CargoService.mesesConCargo(cliente, actual))
                .containsExactly(YearMonth.of(2026, 8), YearMonth.of(2026, 9));
    }
}
