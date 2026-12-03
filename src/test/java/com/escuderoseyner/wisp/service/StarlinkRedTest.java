package com.escuderoseyner.wisp.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

// Validación del Starlink de una red (script 015)
class StarlinkRedTest {

    private static final LocalDate PROXIMO = LocalDate.of(2026, 12, 27);

    @Test
    @DisplayName("Sin Starlink (monto 0 o vacío) no pide nada más")
    void sinStarlinkNoPideNada() {
        assertThat(RedService.problemasStarlink(BigDecimal.ZERO, null, null)).isEmpty();
        assertThat(RedService.problemasStarlink(null, null, null)).isEmpty();
    }

    @Test
    @DisplayName("Con Starlink, el día de pago y la fecha del próximo pago son obligatorios")
    void conStarlinkPideDiaYProximo() {
        assertThat(RedService.problemasStarlink(new BigDecimal("180.00"), null, null))
                .containsExactly("El día de pago del Starlink debe estar entre 1 y 28.",
                        "Indica la fecha del próximo pago del Starlink.");
    }

    @Test
    @DisplayName("El día de pago debe estar entre 1 y 28")
    void diaFueraDeRango() {
        assertThat(RedService.problemasStarlink(new BigDecimal("180.00"), 29, PROXIMO))
                .containsExactly("El día de pago del Starlink debe estar entre 1 y 28.");
        assertThat(RedService.problemasStarlink(new BigDecimal("180.00"), 27, PROXIMO)).isEmpty();
    }

    @Test
    @DisplayName("Un monto negativo se rechaza")
    void montoNegativo() {
        assertThat(RedService.problemasStarlink(new BigDecimal("-1"), 27, PROXIMO))
                .containsExactly("El pago de Starlink no puede ser negativo.");
    }
}
