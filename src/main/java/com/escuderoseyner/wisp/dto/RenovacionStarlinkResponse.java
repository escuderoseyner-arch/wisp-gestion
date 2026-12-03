package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

// Un pago del Starlink registrado (aparece también como gasto en la caja de la red)
public record RenovacionStarlinkResponse(
        Integer id,
        String periodo,          // "2026-12": el mes que cubre
        LocalDate fecha,         // cuándo se pagó
        BigDecimal monto,
        String registradoPor     // nombre del admin
) {
}
