package com.escuderoseyner.wisp.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

// Ajuste o descuento de un mes (solo ADMIN). Negativo = descuento, positivo = recargo.
public record AjusteRequest(
        @NotNull(message = "El monto del ajuste es obligatorio")
        @Digits(integer = 6, fraction = 2, message = "El monto puede tener hasta 6 cifras enteras y 2 decimales")
        BigDecimal monto,

        @NotBlank(message = "El motivo es obligatorio")
        @Size(max = 255, message = "El motivo no puede tener más de 255 caracteres")
        String motivo
) {
}
