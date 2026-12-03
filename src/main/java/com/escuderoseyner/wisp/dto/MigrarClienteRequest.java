package com.escuderoseyner.wisp.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

// Mover a un cliente a otra red (otro MikroTik). Lo demás (nombre, celular, día de pago...) se conserva.
public record MigrarClienteRequest(
        @NotNull(message = "La red de destino es obligatoria")
        Integer redId,

        @NotBlank(message = "El nuevo código es obligatorio")
        @Size(max = 10, message = "El código no puede tener más de 10 caracteres")
        String nuevoCodigo,

        @Size(max = 15, message = "La IP no puede tener más de 15 caracteres")
        String nuevaIp,

        // null = conserva el plan actual (si el plan es de la red anterior, hay que elegir otro)
        Integer planId
) {
}
