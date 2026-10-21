package com.escuderoseyner.wisp.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class RepartoAbonosTest {

    private static final YearMonth SETIEMBRE = YearMonth.of(2026, 9);
    private static final YearMonth OCTUBRE = YearMonth.of(2026, 10);
    private static final YearMonth NOVIEMBRE = YearMonth.of(2026, 11);

    // Cargo de 79.00 con lo ya abonado y sus ajustes
    private static SaldoCargo cargo(int id, YearMonth mes, String abonado, String ajustes) {
        return new SaldoCargo(id, 1, mes, new BigDecimal("79.00"), new BigDecimal(ajustes), new BigDecimal(abonado));
    }

    private static SaldoCargo cargo(int id, YearMonth mes, String abonado) {
        return cargo(id, mes, abonado, "0");
    }

    private static List<RepartoAbonos.Abono> abono(int pagoId, String monto) {
        return List.of(new RepartoAbonos.Abono(pagoId, new BigDecimal(monto)));
    }

    @Test
    @DisplayName("Abono parcial: cubre parte del mes y el mes sigue pendiente")
    void abonoParcial() {
        List<SaldoCargo> cargos = List.of(cargo(1, OCTUBRE, "0"));

        var reparto = RepartoAbonos.repartir(abono(10, "50.00"), cargos);

        assertThat(reparto).containsExactly(new RepartoAbonos.Aplicacion(10, 1, OCTUBRE, new BigDecimal("50.00")));
        assertThat(cargos.get(0).conAbonado(new BigDecimal("50.00")).pendiente()).isEqualByComparingTo("29.00");
        assertThat(cargos.get(0).conAbonado(new BigDecimal("50.00")).pagado()).isFalse();
        assertThat(RepartoAbonos.sobrante(abono(10, "50.00"), reparto)).isEqualByComparingTo("0");
        assertThat(RepartoAbonos.texto(reparto, cargos, BigDecimal.ZERO, "S/", OCTUBRE))
                .isEqualTo("Cubre S/ 50.00 de octubre.");
    }

    @Test
    @DisplayName("Abono que cubre 2 meses: primero el más antiguo completo y lo que sobra al siguiente")
    void cubreDosMeses() {
        // Llegan desordenados: igual se aplica primero a setiembre
        List<SaldoCargo> cargos = List.of(cargo(2, OCTUBRE, "0"), cargo(1, SETIEMBRE, "0"));

        var reparto = RepartoAbonos.repartir(abono(10, "100.00"), cargos);

        assertThat(reparto).containsExactly(
                new RepartoAbonos.Aplicacion(10, 1, SETIEMBRE, new BigDecimal("79.00")),
                new RepartoAbonos.Aplicacion(10, 2, OCTUBRE, new BigDecimal("21.00")));
        assertThat(RepartoAbonos.texto(reparto, cargos, BigDecimal.ZERO, "S/", OCTUBRE))
                .isEqualTo("Cubre septiembre completo y S/ 21.00 de octubre.");
    }

    @Test
    @DisplayName("Un mes que ya tenía un abono parcial se completa con lo que le falta")
    void completaUnMesParcial() {
        List<SaldoCargo> cargos = List.of(cargo(1, OCTUBRE, "50.00"), cargo(2, NOVIEMBRE, "0"));

        var reparto = RepartoAbonos.repartir(abono(11, "79.00"), cargos);

        assertThat(reparto).containsExactly(
                new RepartoAbonos.Aplicacion(11, 1, OCTUBRE, new BigDecimal("29.00")),
                new RepartoAbonos.Aplicacion(11, 2, NOVIEMBRE, new BigDecimal("50.00")));
        assertThat(RepartoAbonos.texto(reparto, cargos, BigDecimal.ZERO, "S/", OCTUBRE))
                .isEqualTo("Cubre octubre completo y S/ 50.00 de noviembre.");
    }

    @Test
    @DisplayName("Saldo a favor: lo que sobra queda a favor y se aplica solo cuando aparece el cargo del mes siguiente")
    void saldoAFavorAlMesSiguiente() {
        // Octubre: paga 100 por un mes de 79 -> quedan 21 a favor
        List<SaldoCargo> soloOctubre = List.of(cargo(1, OCTUBRE, "0"));
        var reparto = RepartoAbonos.repartir(abono(10, "100.00"), soloOctubre);
        BigDecimal aFavor = RepartoAbonos.sobrante(abono(10, "100.00"), reparto);

        assertThat(reparto).containsExactly(new RepartoAbonos.Aplicacion(10, 1, OCTUBRE, new BigDecimal("79.00")));
        assertThat(aFavor).isEqualByComparingTo("21.00");
        assertThat(RepartoAbonos.texto(reparto, soloOctubre, aFavor, "S/", OCTUBRE))
                .isEqualTo("Cubre octubre completo. Quedan S/ 21.00 a favor.");

        // Noviembre: se genera su cargo y los 21 a favor se aplican solos
        List<SaldoCargo> conNoviembre = List.of(cargo(1, OCTUBRE, "79.00"), cargo(2, NOVIEMBRE, "0"));
        var deNoviembre = RepartoAbonos.repartir(abono(10, aFavor.toPlainString()), conNoviembre);

        assertThat(deNoviembre).containsExactly(new RepartoAbonos.Aplicacion(10, 2, NOVIEMBRE, new BigDecimal("21.00")));
        assertThat(conNoviembre.get(1).conAbonado(new BigDecimal("21.00")).pendiente()).isEqualByComparingTo("58.00");
    }

    @Test
    @DisplayName("Sin meses pendientes, todo el abono queda a favor")
    void todoAFavor() {
        List<SaldoCargo> cargos = List.of(cargo(1, OCTUBRE, "79.00"));
        var reparto = RepartoAbonos.repartir(abono(10, "30.00"), cargos);

        assertThat(reparto).isEmpty();
        assertThat(RepartoAbonos.texto(reparto, cargos, new BigDecimal("30.00"), "S/", OCTUBRE))
                .isEqualTo("No tiene meses pendientes: queda S/ 30.00 a favor.");
    }

    @Test
    @DisplayName("Varios abonos con saldo: se usan del más antiguo al más nuevo")
    void variosAbonos() {
        var abonos = List.of(new RepartoAbonos.Abono(10, new BigDecimal("30.00")),
                new RepartoAbonos.Abono(11, new BigDecimal("60.00")));

        var reparto = RepartoAbonos.repartir(abonos, List.of(cargo(1, SETIEMBRE, "0"), cargo(2, OCTUBRE, "0")));

        assertThat(reparto).containsExactly(
                new RepartoAbonos.Aplicacion(10, 1, SETIEMBRE, new BigDecimal("30.00")),
                new RepartoAbonos.Aplicacion(11, 1, SETIEMBRE, new BigDecimal("49.00")),
                new RepartoAbonos.Aplicacion(11, 2, OCTUBRE, new BigDecimal("11.00")));
    }

    @Test
    @DisplayName("Ajuste: un descuento baja lo que debe el mes; si deja 0, el mes queda pagado")
    void ajusteDescuento() {
        SaldoCargo conDescuento = cargo(1, OCTUBRE, "0", "-20.00");
        assertThat(conDescuento.total()).isEqualByComparingTo("59.00");
        assertThat(conDescuento.pendiente()).isEqualByComparingTo("59.00");

        // Con el descuento, 59 ya cubre octubre completo
        var reparto = RepartoAbonos.repartir(abono(10, "59.00"), List.of(conDescuento));
        assertThat(reparto).containsExactly(new RepartoAbonos.Aplicacion(10, 1, OCTUBRE, new BigDecimal("59.00")));
        assertThat(conDescuento.conAbonado(new BigDecimal("59.00")).pagado()).isTrue();

        SaldoCargo exonerado = cargo(2, NOVIEMBRE, "0", "-79.00");
        assertThat(exonerado.pagado()).isTrue();
        assertThat(RepartoAbonos.repartir(abono(10, "10.00"), List.of(exonerado))).isEmpty();
    }

    @Test
    @DisplayName("Ajuste en un mes ya pagado: lo abonado de más se devuelve, primero del abono más nuevo")
    void ajusteEnMesPagado() {
        // Octubre pagado con dos abonos: 39 (antiguo) + 40 (nuevo). Luego un descuento de 50.
        SaldoCargo despues = cargo(1, OCTUBRE, "79.00", "-50.00");
        assertThat(despues.total()).isEqualByComparingTo("29.00");
        assertThat(despues.excedente()).isEqualByComparingTo("50.00");

        var existentes = List.of(new RepartoAbonos.Existente(8, 11, new BigDecimal("40.00")),   // el más nuevo
                new RepartoAbonos.Existente(7, 10, new BigDecimal("39.00")));
        var devoluciones = RepartoAbonos.devolver(existentes, despues.excedente());

        assertThat(devoluciones).containsExactly(
                new RepartoAbonos.Devolucion(8, new BigDecimal("0.00")),    // se borra
                new RepartoAbonos.Devolucion(7, new BigDecimal("29.00")));  // queda lo que debe el mes
    }

    @Test
    @DisplayName("Ajuste de recargo en un mes pagado: vuelve a quedar pendiente por la diferencia")
    void ajusteRecargo() {
        SaldoCargo conRecargo = cargo(1, OCTUBRE, "79.00", "10.00");
        assertThat(conRecargo.pagado()).isFalse();
        assertThat(conRecargo.pendiente()).isEqualByComparingTo("10.00");
    }

    @Test
    @DisplayName("El año del mes solo aparece si no es el año actual")
    void nombreMes() {
        assertThat(RepartoAbonos.nombreMes(NOVIEMBRE, OCTUBRE)).isEqualTo("noviembre");
        assertThat(RepartoAbonos.nombreMes(YearMonth.of(2027, 1), OCTUBRE)).isEqualTo("enero de 2027");
    }
}
