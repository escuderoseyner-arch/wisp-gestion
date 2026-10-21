package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;

// Cuánto de un abono se fue a un mes
public record AplicacionResponse(String periodo, BigDecimal monto) {
}
