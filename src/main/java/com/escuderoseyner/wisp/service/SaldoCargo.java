package com.escuderoseyner.wisp.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;

// Un cargo con la suma de sus ajustes y lo abonado. No se guarda: se arma con las consultas
// de CargoRepository (filas [id, id del cliente, periodo, monto, ajustes, abonado]).
public record SaldoCargo(
        Integer cargoId,
        Integer clienteId,
        YearMonth periodo,
        BigDecimal monto,     // precio del plan cuando se generó
        BigDecimal ajustes,   // suma de los ajustes del ADMIN (negativo = descuento)
        BigDecimal abonado
) {

    public static SaldoCargo de(Object[] fila) {
        return new SaldoCargo((Integer) fila[0], (Integer) fila[1], YearMonth.from((LocalDate) fila[2]),
                decimal(fila[3]), decimal(fila[4]), decimal(fila[5]));
    }

    // Lo que debe ese mes: el monto más los ajustes, nunca menos de 0
    public BigDecimal total() {
        return monto.add(ajustes).max(BigDecimal.ZERO);
    }

    public BigDecimal pendiente() {
        return total().subtract(abonado).max(BigDecimal.ZERO);
    }

    // Un mes está pagado cuando lo abonado cubre su cargo
    public boolean pagado() {
        return pendiente().signum() == 0;
    }

    // Lo abonado de más (pasa cuando un ajuste baja un mes ya pagado)
    public BigDecimal excedente() {
        return abonado.subtract(total()).max(BigDecimal.ZERO);
    }

    public SaldoCargo conAbonado(BigDecimal nuevoAbonado) {
        return new SaldoCargo(cargoId, clienteId, periodo, monto, ajustes, nuevoAbonado);
    }

    // SUM y COALESCE pueden llegar como otro tipo de número según la base
    private static BigDecimal decimal(Object valor) {
        if (valor == null) {
            return BigDecimal.ZERO;
        }
        return valor instanceof BigDecimal b ? b : new BigDecimal(valor.toString());
    }
}
