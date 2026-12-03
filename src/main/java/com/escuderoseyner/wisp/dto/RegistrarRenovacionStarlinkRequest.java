package com.escuderoseyner.wisp.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;

// Un pago del Starlink. Reemplaza al descuento automático de ese mes.
public record RegistrarRenovacionStarlinkRequest(
        @NotBlank(message = "El mes que cubre el pago es obligatorio (formato AAAA-MM)")
        String periodo,

        // Día en que se pagó. Vacío = hoy.
        LocalDate fecha,

        @NotNull(message = "El monto es obligatorio")
        @DecimalMin(value = "0.01", message = "El monto debe ser mayor que 0")
        @Digits(integer = 6, fraction = 2, message = "El monto tiene demasiados dígitos")
        BigDecimal monto
) {
}
