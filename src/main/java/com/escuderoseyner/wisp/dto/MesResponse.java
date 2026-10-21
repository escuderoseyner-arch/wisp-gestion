package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// Un mes de un cliente: su cargo, lo abonado, lo pendiente y su estado
public record MesResponse(
        Integer cargoId,
        String periodo,           // "2026-10"
        EstadoMes estado,
        LocalDate vence,          // día de pago + tolerancia
        BigDecimal montoOriginal, // precio del plan cuando se generó el cargo
        BigDecimal ajuste,        // suma de los ajustes del ADMIN (negativo = descuento)
        BigDecimal cargo,         // lo que debe ese mes: montoOriginal + ajuste
        BigDecimal abonado,
        BigDecimal pendiente,
        List<AjusteResponse> ajustes
) {
}
