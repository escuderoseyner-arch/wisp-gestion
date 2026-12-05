package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.util.List;

// Panel de estadísticas de cobranza de un mes: el total (o solo una red), el desglose por red y los
// bloques del tablero. Los bloques siguen el filtro de red elegido (el total); "tendencia" siempre
// son los 6 meses hasta el mes pedido.
public record EstadisticasResponse(
        String periodo,                        // "2026-10"
        String moneda,
        Indicadores total,
        List<RedEstadistica> redes,
        String redesTodas,                     // "Shiaunto + Porvenir": las que suma "Todas las redes"; "" = ninguna marcada
        List<DiaCobrado> cobradoPorDia,        // un elemento por día del mes (1 al último), con 0 si no hubo
        List<ClienteConDeuda> topDeudores,     // hasta 5, de mayor a menor deuda vencida
        List<ClienteIrregular> irregulares,    // pagaron tarde al menos 2 meses de los últimos 6
        List<PlanCantidad> clientesPorPlan,    // clientes vigentes por plan, de más a menos
        List<MesCobranza> tendencia            // 6 meses, del más antiguo al pedido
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

    public record DiaCobrado(int dia, BigDecimal monto) {
    }

    public record ClienteIrregular(Integer clienteId, String codigo, String nombres, int mesesPagadosTarde) {
    }

    public record PlanCantidad(String plan, int clientes) {
    }

    // porcentaje null si ese mes no tenía cargos
    public record MesCobranza(String periodo, BigDecimal porcentajeCobranza) {
    }
}
