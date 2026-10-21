package com.escuderoseyner.wisp.dto;

import com.escuderoseyner.wisp.model.EstadoCliente;

import java.math.BigDecimal;
import java.util.List;

// Situación de un cliente: lo que usa la ficha del cliente y la ventana "Registrar pago"
public record EstadoCuentaResponse(
        ClienteDelPago cliente,
        String moneda,
        List<MesResponse> meses,          // todos sus cargos, el más reciente primero
        List<PagoResponse> historial,     // todos sus abonos, el más reciente primero
        BigDecimal totalPendiente,        // lo que falta pagar de todos sus meses (vencidos o no)
        BigDecimal deudaVencida,          // lo pendiente de los meses VENCIDOS
        int mesesVencidos,
        BigDecimal saldoAFavor
) {

    public record ClienteDelPago(Integer id, String codigo, String nombres, String planNombre,
                                 BigDecimal precioPlan, EstadoCliente estado) {
    }
}
