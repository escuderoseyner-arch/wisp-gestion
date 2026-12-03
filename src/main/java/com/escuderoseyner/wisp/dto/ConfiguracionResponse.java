package com.escuderoseyner.wisp.dto;

// Configuración completa de la empresa. Solo la ve el ADMIN.
public record ConfiguracionResponse(
        String nombreEmpresa,
        String ruc,
        String logoUrl,
        String whatsappSoporte,
        String codigoPais,
        String yapeNumero,
        String yapeTitular,
        String cuentaBancaria,
        Integer diasTolerancia,
        String plantillaRecordatorio,
        String moneda,
        String avisoTextoSuave,
        String avisoTextoVencido,
        String avisoTextoSuspendido,
        String avisoTextoNivel2,
        Integer castigoNivel1BajadaMbps,
        Integer castigoNivel1SubidaMbps,
        Integer castigoNivel2BajadaMbps,
        Integer castigoNivel2SubidaMbps,
        Integer castigoGraciaHoras
) {
}
