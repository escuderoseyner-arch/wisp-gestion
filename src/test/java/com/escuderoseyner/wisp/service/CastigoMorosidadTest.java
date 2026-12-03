package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// Día de pago 5 y tolerancia 3: un mes con algo pendiente queda vencido a partir del día 9
// (día de pago + tolerancia; ver CalculadoraEstadoMes.vencimiento).
class CastigoMorosidadTest {

    private static final int TOLERANCIA = 3;
    private static final int GRACIA = 24;
    private static final LocalDate HOY = LocalDate.of(2026, 12, 20);
    private static final LocalDateTime T = LocalDateTime.of(2026, 12, 1, 10, 0);

    private static Cliente cliente() {
        Cliente c = new Cliente();
        c.setDiaPago(5);
        return c;
    }

    private static Map<YearMonth, BigDecimal> pendiente(String... meses) {
        Map<YearMonth, BigDecimal> mapa = new HashMap<>();
        for (String mes : meses) {
            mapa.put(YearMonth.parse(mes), new BigDecimal("60.00"));
        }
        return mapa;
    }

    @Test
    @DisplayName("Sin nada pendiente: sin castigo")
    void sinPendientes() {
        assertThat(CastigoMorosidad.nivel(cliente(), Map.of(), TOLERANCIA, HOY))
                .isEqualTo(CastigoMorosidad.SIN_CASTIGO);
    }

    @Test
    @DisplayName("Un mes pendiente ya vencido: nivel 1")
    void unMesVencido() {
        assertThat(CastigoMorosidad.nivel(cliente(), pendiente("2026-11"), TOLERANCIA, HOY))
                .isEqualTo(CastigoMorosidad.NIVEL_1);
    }

    @Test
    @DisplayName("Mes pendiente aún dentro de la tolerancia (solo aviso suave): sin castigo")
    void aunEnTolerancia() {
        // Día de pago 5 + tolerancia 3 = día 8: el 7 todavía no vence
        LocalDate siete = LocalDate.of(2026, 12, 7);
        assertThat(CastigoMorosidad.nivel(cliente(), pendiente("2026-12"), TOLERANCIA, siete))
                .isEqualTo(CastigoMorosidad.SIN_CASTIGO);
    }

    @Test
    @DisplayName("Dos meses vencidos: nivel 2")
    void dosMesesVencidos() {
        assertThat(CastigoMorosidad.nivel(cliente(), pendiente("2026-10", "2026-11"), TOLERANCIA, HOY))
                .isEqualTo(CastigoMorosidad.NIVEL_2);
    }

    @Test
    @DisplayName("Tres meses vencidos sigue siendo nivel 2")
    void tresMesesVencidos() {
        assertThat(CastigoMorosidad.nivel(cliente(), pendiente("2026-09", "2026-10", "2026-11"), TOLERANCIA, HOY))
                .isEqualTo(CastigoMorosidad.NIVEL_2);
    }

    @Test
    @DisplayName("Nivel 1 registra el inicio del aviso y no lo reinicia")
    void registrarNivel1ConservaFecha() {
        Cliente c = cliente();
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_1, T);
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_1, T.plusDays(3));

        assertThat(c.getAvisoNivel1Desde()).isEqualTo(T);
        assertThat(c.getAvisoNivel2Desde()).isNull();
    }

    @Test
    @DisplayName("Nivel 2 registra también el segundo aviso")
    void registrarNivel2() {
        Cliente c = cliente();
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_1, T);
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_2, T.plusDays(30));

        assertThat(c.getAvisoNivel1Desde()).isEqualTo(T);
        assertThat(c.getAvisoNivel2Desde()).isEqualTo(T.plusDays(30));
    }

    @Test
    @DisplayName("Si baja de nivel 2 a 1, borra solo el nivel 2")
    void bajarDeNivel2() {
        Cliente c = cliente();
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_2, T);
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_1, T.plusDays(30));

        assertThat(c.getAvisoNivel1Desde()).isEqualTo(T);
        assertThat(c.getAvisoNivel2Desde()).isNull();
    }

    @Test
    @DisplayName("Al quedar al día borra los dos niveles")
    void alDiaBorraTodo() {
        Cliente c = cliente();
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_2, T);
        CastigoMorosidad.registrar(c, CastigoMorosidad.SIN_CASTIGO, T.plusDays(1));

        assertThat(c.getAvisoNivel1Desde()).isNull();
        assertThat(c.getAvisoNivel2Desde()).isNull();
    }

    @Test
    @DisplayName("El castigo 1 empieza 24 h después del primer aviso")
    void castigo1Tras24Horas() {
        Cliente c = cliente();
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_1, T);

        assertThat(CastigoMorosidad.castigoAplicado(c, GRACIA, T.plusHours(23))).isEqualTo(CastigoMorosidad.SIN_CASTIGO);
        assertThat(CastigoMorosidad.castigoAplicado(c, GRACIA, T.plusHours(24))).isEqualTo(CastigoMorosidad.NIVEL_1);
    }

    @Test
    @DisplayName("Con nivel 2 nuevo, el castigo 1 se mantiene hasta cumplir las 24 h del segundo aviso")
    void castigo2EsperaSuSegundoAviso() {
        Cliente c = cliente();
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_1, T);
        LocalDateTime segundoAviso = T.plusHours(48);
        CastigoMorosidad.registrar(c, CastigoMorosidad.NIVEL_2, segundoAviso);

        // Ya pasaron 24 h del primer aviso y todavía no del segundo: sigue el castigo 1, no vuelve al plan
        assertThat(CastigoMorosidad.castigoAplicado(c, GRACIA, segundoAviso.plusHours(23)))
                .isEqualTo(CastigoMorosidad.NIVEL_1);
        assertThat(CastigoMorosidad.castigoAplicado(c, GRACIA, segundoAviso.plusHours(24)))
                .isEqualTo(CastigoMorosidad.NIVEL_2);
    }

    @Test
    @DisplayName("La velocidad que va al MikroTik baja con el castigo y nunca supera la del plan")
    void velocidadDeseadaRespetaElPlan() {
        ConfiguracionService.Castigo cfg = new ConfiguracionService.Castigo(10, 5, 5, 1, GRACIA);
        Cliente plan15 = conPlan(15, 5);
        Cliente plan8 = conPlan(8, 3);

        assertThat(SincronizacionService.velocidadDeseada(plan15, CastigoMorosidad.SIN_CASTIGO, cfg))
                .isEqualTo(FormatoRouterOs.maxLimit(5, 15));
        assertThat(SincronizacionService.velocidadDeseada(plan15, CastigoMorosidad.NIVEL_1, cfg))
                .isEqualTo(FormatoRouterOs.maxLimit(5, 10));
        assertThat(SincronizacionService.velocidadDeseada(plan15, CastigoMorosidad.NIVEL_2, cfg))
                .isEqualTo(FormatoRouterOs.maxLimit(1, 5));
        // Plan más lento que el castigo: el castigo no lo acelera
        assertThat(SincronizacionService.velocidadDeseada(plan8, CastigoMorosidad.NIVEL_1, cfg))
                .isEqualTo(FormatoRouterOs.maxLimit(3, 8));
    }

    private static Cliente conPlan(int bajada, int subida) {
        com.escuderoseyner.wisp.model.Plan plan = new com.escuderoseyner.wisp.model.Plan();
        plan.setBajadaMbps(bajada);
        plan.setSubidaMbps(subida);
        Cliente c = new Cliente();
        c.setPlan(plan);
        return c;
    }

    @Test
    @DisplayName("Sin avisos no hay castigo")
    void sinAvisosSinCastigo() {
        assertThat(CastigoMorosidad.castigoAplicado(cliente(), GRACIA, T.plusYears(1)))
                .isEqualTo(CastigoMorosidad.SIN_CASTIGO);
    }
}
