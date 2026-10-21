package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AvisoWifiTest {

    private static final int TOLERANCIA = 3;

    // Cliente desde agosto de 2026, paga el día 10
    private Cliente cliente() {
        Cliente c = new Cliente();
        c.setId(1);
        c.setDiaPago(10);
        c.setFechaInicio(LocalDate.of(2026, 8, 1));
        return c;
    }

    @Test
    @DisplayName("Sin aviso antes del día de pago; suave desde ese día; vencido después de la tolerancia")
    void etapas() {
        // Agosto y setiembre pagados: solo octubre tiene algo pendiente
        Map<YearMonth, BigDecimal> pendientes = Map.of(YearMonth.of(2026, 10), new BigDecimal("79.00"));
        Cliente c = cliente();

        assertThat(AvisoWifi.etapa(c, pendientes, TOLERANCIA, LocalDate.of(2026, 10, 9))).isEqualTo(AvisoWifi.Etapa.NINGUNA);
        assertThat(AvisoWifi.etapa(c, pendientes, TOLERANCIA, LocalDate.of(2026, 10, 10))).isEqualTo(AvisoWifi.Etapa.SUAVE);
        assertThat(AvisoWifi.etapa(c, pendientes, TOLERANCIA, LocalDate.of(2026, 10, 13))).isEqualTo(AvisoWifi.Etapa.SUAVE);
        assertThat(AvisoWifi.etapa(c, pendientes, TOLERANCIA, LocalDate.of(2026, 10, 14))).isEqualTo(AvisoWifi.Etapa.VENCIDO);
    }

    @Test
    @DisplayName("Meses en aviso: los que tienen algo pendiente y ya llegó su día de pago; el monto es lo pendiente real")
    void meses() {
        Cliente c = cliente();
        LocalDate hoy = LocalDate.of(2026, 10, 12);
        // Agosto con un abono parcial (le faltan 30), setiembre y octubre completos por pagar, noviembre aún no llega
        Map<YearMonth, BigDecimal> pendientes = Map.of(
                YearMonth.of(2026, 8), new BigDecimal("30.00"),
                YearMonth.of(2026, 9), new BigDecimal("79.00"),
                YearMonth.of(2026, 10), new BigDecimal("79.00"),
                YearMonth.of(2026, 11), new BigDecimal("79.00"));

        List<YearMonth> meses = AvisoWifi.mesesEnAviso(c, pendientes, hoy);
        assertThat(meses).containsExactly(YearMonth.of(2026, 8), YearMonth.of(2026, 9), YearMonth.of(2026, 10));
        assertThat(AvisoWifi.montoEnAviso(pendientes, meses)).isEqualByComparingTo("188.00");
        assertThat(AvisoWifi.etapa(c, pendientes, TOLERANCIA, hoy)).isEqualTo(AvisoWifi.Etapa.VENCIDO);
        assertThat(AvisoWifi.mesesEnAviso(c, Map.of(), hoy)).isEmpty();
    }

    @Test
    @DisplayName("Las filas de cargos se agrupan por cliente y solo quedan los meses con algo pendiente")
    void agruparPendientes() {
        LocalDate octubre = LocalDate.of(2026, 10, 1);
        // [id, cliente, periodo, monto, ajustes, abonado]
        var pendientes = AvisoWifi.agruparPendientes(List.<Object[]>of(
                new Object[]{1, 7, octubre, new BigDecimal("79.00"), BigDecimal.ZERO, new BigDecimal("21.00")},
                new Object[]{2, 8, octubre, new BigDecimal("79.00"), BigDecimal.ZERO, new BigDecimal("79.00")},
                new Object[]{3, 9, octubre, new BigDecimal("79.00"), new BigDecimal("-79.00"), BigDecimal.ZERO}));

        assertThat(pendientes.get(7)).containsEntry(YearMonth.of(2026, 10), new BigDecimal("58.00"));
        assertThat(pendientes).doesNotContainKeys(8, 9); // pagado y exonerado con un ajuste
    }

    @Test
    @DisplayName("Las IP .1 a .10 (MikroTik e infraestructura) nunca reciben aviso")
    void ipInfraestructura() {
        assertThat(AvisoWifi.ipPermitida("192.168.10.1")).isFalse();
        assertThat(AvisoWifi.ipPermitida("192.168.10.10")).isFalse();
        assertThat(AvisoWifi.ipPermitida("192.168.10.10/32")).isFalse();
        assertThat(AvisoWifi.ipPermitida("192.168.10.11")).isTrue();
        assertThat(AvisoWifi.ipPermitida("192.168.10.11/32")).isTrue();
        assertThat(AvisoWifi.ipPermitida(null)).isFalse();
        assertThat(AvisoWifi.ipPermitida("no-es-ip")).isFalse();
    }

    @Test
    @DisplayName("\"Entendido\" dura hasta mañana a las 8:00, aunque se toque cerca de medianoche")
    void entendido() {
        assertThat(AvisoWifi.pospuestoHasta(LocalDateTime.of(2026, 10, 13, 23, 50)))
                .isEqualTo(LocalDateTime.of(2026, 10, 14, 8, 0));
        assertThat(AvisoWifi.pospuestoHasta(LocalDateTime.of(2026, 10, 13, 7, 0)))
                .isEqualTo(LocalDateTime.of(2026, 10, 14, 8, 0));

        Cliente c = cliente();
        c.setAvisoPospuestoHasta(LocalDateTime.of(2026, 10, 14, 8, 0));
        assertThat(AvisoWifi.pospuesto(c, LocalDateTime.of(2026, 10, 14, 7, 59))).isTrue();
        assertThat(AvisoWifi.pospuesto(c, LocalDateTime.of(2026, 10, 14, 8, 0))).isFalse();
    }
}
