package com.escuderoseyner.wisp.dto;

import java.math.BigDecimal;
import java.util.List;

// Caja combinada: las redes marcadas "caja combinada" juntas. Los totales son la suma de sus cajas.
public record CajaCombinadaResponse(
        String nombre,                       // "Shiaunto + Porvenir"
        String moneda,
        String mes,                          // "2026-10" (mes actual)
        BigDecimal saldo,
        BigDecimal ingresosMes,
        BigDecimal descuentosMes,
        BigDecimal retirosMes,
        List<CajaDetalleResponse> cajas      // una por red, con su Starlink (monto y próximo pago)
) {
}
