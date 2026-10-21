package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// Pantalla de pagos de un mes: totales y el cargo de cada cliente de ese mes (incluye retirados después)
public record ResumenMesResponse(
        String periodo,           // "2026-10"
        String moneda,
        BigDecimal esperado,      // suma de los cargos de ese mes
        BigDecimal cobrado,       // abonos recibidos en ese mes (fecha de pago), vayan al mes que vayan
        BigDecimal pendiente,     // lo que falta pagar de los cargos de ese mes
        int pagados,
        int pendientes,
        int vencidos,
        List<FilaMes> clientes
) {

    public record FilaMes(
            Integer clienteId,
            String codigo,
            String nombres,
            String zona,
            String planNombre,
            BigDecimal cargo,
            BigDecimal abonado,
            BigDecimal pendiente,
            EstadoMes estado,
            LocalDate vence,
            boolean retirado      // hoy está retirado (ese mes todavía era cliente)
    ) {
    }
}
