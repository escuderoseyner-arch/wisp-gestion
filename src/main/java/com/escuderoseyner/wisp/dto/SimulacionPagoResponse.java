package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.util.List;

// Cómo se repartiría un abono. No guarda nada.
public record SimulacionPagoResponse(
        String moneda,
        BigDecimal monto,
        List<RepartoMes> reparto,     // del mes más antiguo al más reciente
        BigDecimal saldoAFavor,       // lo que quedaría a favor después de este abono
        String texto                  // "Cubre octubre completo y S/ 21.00 de noviembre."
) {

    public record RepartoMes(String periodo, BigDecimal monto, BigDecimal pendienteAntes, boolean completo) {
    }
}
