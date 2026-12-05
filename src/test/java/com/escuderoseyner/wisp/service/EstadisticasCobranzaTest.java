package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EstadisticasCobranzaTest {

    private static final int TOLERANCIA = 3;
    private static final YearMonth DICIEMBRE = YearMonth.of(2026, 12);
    private static final LocalDate HOY = LocalDate.of(2026, 12, 20);

    private static Cliente cliente(int id, String codigo, int diaPago) {
        Cliente c = new Cliente();
        c.setId(id);
        c.setCodigo(codigo);
        c.setNombres("Cliente " + codigo);
        c.setDiaPago(diaPago);
        return c;
    }

    // Cargo de 60 con lo abonado indicado
    private static SaldoCargo cargo(int clienteId, YearMonth mes, String abonado) {
        return new SaldoCargo(clienteId * 100 + mes.getMonthValue(), clienteId, mes, new BigDecimal("60.00"),
                BigDecimal.ZERO, new BigDecimal(abonado));
    }

    @Test
    @DisplayName("Cuenta al día y atrasados, y elige al de mayor deuda vencida hasta el mes pedido")
    void clientesAlDiaYAtrasados() {
        Cliente a = cliente(1, "C-01", 5);   // debe octubre y diciembre (ambos vencidos)
        Cliente b = cliente(2, "C-02", 5);   // debe 60 de noviembre
        Cliente c = cliente(3, "C-03", 5);   // sin cargos hasta diciembre (solo enero)
        Cliente d = cliente(4, "C-04", 5);   // al día
        Cliente f = cliente(5, "C-05", 28);  // diciembre pendiente, pero aún no vence (28 + 3 = 31)

        List<EstadisticasCobranza.Grupo> grupos = List.of(
                new EstadisticasCobranza.Grupo(a, List.of(
                        cargo(1, YearMonth.of(2026, 10), "0"),
                        cargo(1, YearMonth.of(2026, 11), "60"),
                        cargo(1, DICIEMBRE, "0"),
                        cargo(1, YearMonth.of(2027, 1), "0"))),   // enero no cuenta para diciembre
                new EstadisticasCobranza.Grupo(b, List.of(cargo(2, YearMonth.of(2026, 11), "0"))),
                new EstadisticasCobranza.Grupo(c, List.of(cargo(3, YearMonth.of(2027, 1), "0"))),
                new EstadisticasCobranza.Grupo(d, List.of(cargo(4, DICIEMBRE, "60"))),
                new EstadisticasCobranza.Grupo(f, List.of(cargo(5, DICIEMBRE, "0"))));

        EstadisticasCobranza.Clientes r = EstadisticasCobranza.clientes(grupos, DICIEMBRE, HOY, TOLERANCIA);

        assertThat(r.alDia()).isEqualTo(2);       // d y f
        assertThat(r.atrasados()).isEqualTo(2);   // a y b
        assertThat(r.mayorDeuda().codigo()).isEqualTo("C-01");
        assertThat(r.mayorDeuda().deuda()).isEqualByComparingTo("120.00"); // octubre 60 + diciembre 60
    }

    @Test
    @DisplayName("Sin atrasados no hay cliente con más deuda")
    void sinAtrasados() {
        Cliente d = cliente(4, "C-04", 5);
        var r = EstadisticasCobranza.clientes(
                List.of(new EstadisticasCobranza.Grupo(d, List.of(cargo(4, DICIEMBRE, "60")))),
                DICIEMBRE, HOY, TOLERANCIA);

        assertThat(r.alDia()).isEqualTo(1);
        assertThat(r.atrasados()).isZero();
        assertThat(r.mayorDeuda()).isNull();
    }

    @Test
    @DisplayName("Los deudores van de mayor a menor deuda, a igual deuda por código")
    void deudoresOrdenados() {
        Cliente a = cliente(1, "C-01", 5);   // 120 vencidos
        Cliente b = cliente(2, "C-02", 5);   // 60 vencido
        Cliente c = cliente(3, "C-03", 5);   // 60 vencido (empata con C-02)
        var r = EstadisticasCobranza.clientes(List.of(
                new EstadisticasCobranza.Grupo(c, List.of(cargo(3, YearMonth.of(2026, 11), "0"))),
                new EstadisticasCobranza.Grupo(b, List.of(cargo(2, YearMonth.of(2026, 11), "0"))),
                new EstadisticasCobranza.Grupo(a, List.of(cargo(1, YearMonth.of(2026, 10), "0"),
                        cargo(1, YearMonth.of(2026, 11), "0")))),
                DICIEMBRE, HOY, TOLERANCIA);

        assertThat(r.deudores()).extracting(EstadisticasCobranza.ClienteConDeuda::codigo)
                .containsExactly("C-01", "C-02", "C-03");
    }

    @Test
    @DisplayName("Irregular: pagó después del vencimiento al menos 2 meses (un abono a tiempo no cuenta)")
    void irregulares() {
        // Vence el día 5 + 3 de tolerancia = día 8 de cada mes
        Cliente a = cliente(1, "C-01", 5);
        Cliente b = cliente(2, "C-02", 5);
        Cliente c = cliente(3, "C-03", 5);
        List<EstadisticasCobranza.CargoLiquidado> cargos = List.of(
                new EstadisticasCobranza.CargoLiquidado(a, YearMonth.of(2026, 10), true, LocalDate.of(2026, 10, 20)),
                new EstadisticasCobranza.CargoLiquidado(a, YearMonth.of(2026, 11), true, LocalDate.of(2026, 11, 9)),
                new EstadisticasCobranza.CargoLiquidado(a, DICIEMBRE, true, LocalDate.of(2026, 12, 2)),
                new EstadisticasCobranza.CargoLiquidado(b, YearMonth.of(2026, 10), true, LocalDate.of(2026, 10, 20)),
                new EstadisticasCobranza.CargoLiquidado(b, YearMonth.of(2026, 11), true, LocalDate.of(2026, 11, 8)),
                new EstadisticasCobranza.CargoLiquidado(c, YearMonth.of(2026, 10), true, LocalDate.of(2026, 10, 9)),
                new EstadisticasCobranza.CargoLiquidado(c, YearMonth.of(2026, 11), false, null));

        List<EstadisticasCobranza.Irregular> r = EstadisticasCobranza.irregulares(cargos, TOLERANCIA, 2);

        assertThat(r).extracting(EstadisticasCobranza.Irregular::codigo).containsExactly("C-01");
        assertThat(r.get(0).mesesPagadosTarde()).isEqualTo(2);
    }

    @Test
    @DisplayName("Porcentaje de cobranza: lo cobrado sobre lo esperado, con un decimal")
    void porcentaje() {
        assertThat(EstadisticasCobranza.porcentajeCobranza(new BigDecimal("300.00"), new BigDecimal("60.00")))
                .isEqualByComparingTo("80.0");
        assertThat(EstadisticasCobranza.porcentajeCobranza(new BigDecimal("300.00"), new BigDecimal("100.00")))
                .isEqualByComparingTo("66.7");
    }

    @Test
    @DisplayName("Sin nada esperado el porcentaje no existe")
    void porcentajeSinEsperado() {
        assertThat(EstadisticasCobranza.porcentajeCobranza(BigDecimal.ZERO, BigDecimal.ZERO)).isNull();
    }
}
