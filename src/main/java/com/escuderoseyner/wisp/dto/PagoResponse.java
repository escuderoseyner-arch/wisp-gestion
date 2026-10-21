package com.escuderoseyner.wisp.dto;

import com.escuderoseyner.wisp.model.MetodoPago;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// Un abono y a qué meses se aplicó
public record PagoResponse(
        Integer id,
        BigDecimal monto,
        LocalDate fechaPago,
        MetodoPago metodo,
        String observacion,
        String registradoPor,               // nombre del admin u operador
        List<AplicacionResponse> aplicadoA, // del mes más antiguo al más reciente
        BigDecimal aFavor                   // lo que de este abono todavía no cubre ningún mes
) {
}
