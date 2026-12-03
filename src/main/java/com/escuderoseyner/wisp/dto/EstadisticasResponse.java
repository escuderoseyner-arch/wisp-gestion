package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.util.List;

// Panel de estadísticas de cobranza de un mes: el total (o solo una red) y el desglose por red
public record EstadisticasResponse(
        String periodo,                  // "2026-10"
        String moneda,
        Indicadores total,
        List<RedEstadistica> redes
) {

    public record Indicadores(
            BigDecimal esperado,               // suma de los cargos del mes
            BigDecimal cobrado,                // abonos recibidos en el mes (como en la Caja)
            BigDecimal pendiente,              // lo que falta pagar de los cargos del mes
            BigDecimal porcentajeCobranza,     // (esperado - pendiente) / esperado, 0 a 100; null si no hay cargos
            int clientesAlDia,
            int clientesAtrasados,             // con algún mes vencido sin pagar, hasta el mes pedido
            ClienteConDeuda clienteMayorDeuda  // null si nadie está atrasado
    ) {
    }

    public record ClienteConDeuda(Integer clienteId, String codigo, String nombres, BigDecimal deuda) {
    }

    public record RedEstadistica(Integer redId, String redNombre, Indicadores indicadores) {
    }
}
