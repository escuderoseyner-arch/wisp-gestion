package com.escuderoseyner.wisp.dto;

import com.escuderoseyner.wisp.model.MetodoPago;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

// Un abono: solo el monto entregado. El servidor decide a qué meses se aplica.
public record RegistrarPagoRequest(
        @NotNull(message = "Falta el cliente")
        Integer clienteId,

        @NotNull(message = "El monto es obligatorio")
        @Positive(message = "El monto debe ser mayor que 0")
        @Digits(integer = 6, fraction = 2, message = "El monto puede tener hasta 6 cifras enteras y 2 decimales")
        BigDecimal monto,

        @NotNull(message = "La fecha de pago es obligatoria")
        @PastOrPresent(message = "La fecha de pago no puede ser futura")
        LocalDate fechaPago,

        @NotNull(message = "Elige el método de pago")
        MetodoPago metodo,

        @Size(max = 255, message = "La observación no puede tener más de 255 caracteres")
        String observacion
) {
}
