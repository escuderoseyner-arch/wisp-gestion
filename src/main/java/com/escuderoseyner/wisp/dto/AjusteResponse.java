package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record AjusteResponse(
        Integer id,
        BigDecimal monto,        // negativo = descuento, positivo = recargo
        String motivo,
        String hechoPor,         // nombre del admin
        LocalDateTime fecha
) {
}
