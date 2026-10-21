package com.escuderoseyner.wisp.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

// "¿Cómo se repartiría este monto?" antes de registrar el abono
public record SimularPagoRequest(
        @NotNull(message = "Falta el cliente")
        Integer clienteId,

        @NotNull(message = "El monto es obligatorio")
        @Positive(message = "El monto debe ser mayor que 0")
        @Digits(integer = 6, fraction = 2, message = "El monto puede tener hasta 6 cifras enteras y 2 decimales")
        BigDecimal monto
) {
}
