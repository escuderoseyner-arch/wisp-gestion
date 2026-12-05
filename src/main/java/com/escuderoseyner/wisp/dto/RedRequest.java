package com.escuderoseyner.wisp.dto;

import com.escuderoseyner.wisp.model.ModoRed;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

// Editar una red. El token no se cambia aquí: tiene su propio endpoint.
public record RedRequest(
        @NotBlank(message = "El nombre de la red es obligatorio")
        @Size(max = 60, message = "El nombre de la red no puede tener más de 60 caracteres")
        String nombre,

        @NotBlank(message = "El prefijo de los códigos es obligatorio")
        @Pattern(regexp = "^\\s*[A-Za-z]{1,4}-\\s*$", message = "El prefijo debe tener de 1 a 4 letras y terminar en guion (ej: C- o CP-)")
        String prefijoCodigo,

        @NotBlank(message = "La cola padre es obligatoria")
        @Size(max = 40, message = "La cola padre no puede tener más de 40 caracteres")
        String colaPadre,

        @Size(max = 500, message = "Las colas protegidas no pueden tener más de 500 caracteres")
        String colasProtegidas,

        @NotNull(message = "El intervalo de consulta es obligatorio")
        @Min(value = 30, message = "El intervalo de consulta debe estar entre 30 y 3600 segundos")
        @Max(value = 3600, message = "El intervalo de consulta debe estar entre 30 y 3600 segundos")
        Integer intervaloSegundos,

        @NotNull(message = "El modo es obligatorio")
        ModoRed modo,

        // Pago mensual del Starlink (script 015). null o 0 = la red no tiene Starlink.
        @DecimalMin(value = "0", message = "El pago de Starlink no puede ser negativo")
        @Digits(integer = 6, fraction = 2, message = "El pago de Starlink tiene demasiados dígitos")
        BigDecimal starlinkMonto,

        @Min(value = 1, message = "El día de pago del Starlink debe estar entre 1 y 28")
        @Max(value = 28, message = "El día de pago del Starlink debe estar entre 1 y 28")
        Integer starlinkDiaPago,

        LocalDate starlinkProximoPago,

        // Caja combinada (script 017). null = no va en la caja combinada
        Boolean cajaCombinada
) implements DatosRed {
}
