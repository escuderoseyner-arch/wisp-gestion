package com.escuderoseyner.wisp.dto;

// Estado de un mes para un cliente. No se guarda en la base de datos: se calcula.
public enum EstadoMes {
    PAGADO,     // lo abonado cubre su cargo
    PENDIENTE,  // le falta, pero aún no pasa el día de pago + los días de tolerancia
    VENCIDO,    // le falta y ya pasó ese plazo
    NO_APLICA   // sin cargo: antes de su fecha de inicio o después de su retiro
}
