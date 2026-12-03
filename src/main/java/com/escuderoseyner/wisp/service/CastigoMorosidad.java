package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.Map;

// Reducción de velocidad por morosidad. Sin base de datos ni Spring (ver CastigoMorosidadTest).
//
//  - Nivel 1: 1 mes vencido (ya pasó día de pago + tolerancia). Queda en aviso desde ese momento.
//  - Nivel 2: 2 o más meses vencidos. Queda en aviso desde el segundo aviso.
//  - Castigo: cada nivel reduce la velocidad 'horasGracia' después de empezar su aviso.
//    Si el cliente tiene nivel 2 y ya pasaron sus 24 h, va a la velocidad de castigo 2.
//    Si solo está cumplido el nivel 1, va a la velocidad de castigo 1.
//  - Al quedar al día, los dos niveles se borran y la velocidad vuelve a la del plan.
public final class CastigoMorosidad {

    public static final int SIN_CASTIGO = 0;
    public static final int NIVEL_1 = 1;
    public static final int NIVEL_2 = 2;

    private CastigoMorosidad() {
    }

    // Cuántos meses vencidos tiene (con algo pendiente): 0, 1 o 2 (2 = "2 o más")
    public static int nivel(Cliente cliente, Map<YearMonth, BigDecimal> pendientes, int diasTolerancia, LocalDate hoy) {
        long vencidos = AvisoWifi.mesesEnAviso(cliente, pendientes, hoy).stream()
                .filter(m -> hoy.isAfter(CalculadoraEstadoMes.vencimiento(cliente, m, diasTolerancia)))
                .count();
        if (vencidos >= 2) {
            return NIVEL_2;
        }
        return vencidos == 1 ? NIVEL_1 : SIN_CASTIGO;
    }

    // Anota cuándo empezó cada nivel. Al bajar de nivel 2 a 1 se borra solo el nivel 2.
    // Un nivel que ya estaba anotado conserva su fecha (no se reinicia el reloj de las 24 h).
    public static void registrar(Cliente cliente, int nivel, LocalDateTime ahora) {
        if (nivel == SIN_CASTIGO) {
            cliente.setAvisoNivel1Desde(null);
            cliente.setAvisoNivel2Desde(null);
            return;
        }
        if (cliente.getAvisoNivel1Desde() == null) {
            cliente.setAvisoNivel1Desde(ahora);
        }
        if (nivel == NIVEL_2) {
            if (cliente.getAvisoNivel2Desde() == null) {
                cliente.setAvisoNivel2Desde(ahora);
            }
        } else {
            cliente.setAvisoNivel2Desde(null);
        }
    }

    // Qué castigo corresponde AHORA: 2, 1 o 0 (sin castigo).
    public static int castigoAplicado(Cliente cliente, int horasGracia, LocalDateTime ahora) {
        if (cumplido(cliente.getAvisoNivel2Desde(), horasGracia, ahora)) {
            return NIVEL_2;
        }
        return cumplido(cliente.getAvisoNivel1Desde(), horasGracia, ahora) ? NIVEL_1 : SIN_CASTIGO;
    }

    private static boolean cumplido(LocalDateTime desde, int horasGracia, LocalDateTime ahora) {
        return desde != null && !ahora.isBefore(desde.plusHours(horasGracia));
    }
}
