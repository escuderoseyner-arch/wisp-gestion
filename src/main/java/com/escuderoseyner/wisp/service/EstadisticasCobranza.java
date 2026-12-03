package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;

// Cuentas del panel de estadísticas. Sin base de datos ni Spring (ver EstadisticasCobranzaTest).
//
//  - Atrasado: tiene algún mes (hasta el mes pedido) con algo pendiente cuyo vencimiento ya pasó.
//    Es la misma regla del panel de inicio, así que para el mes actual coinciden.
//  - Al día: tiene cargos hasta ese mes y no está atrasado.
public final class EstadisticasCobranza {

    private EstadisticasCobranza() {
    }

    // Un cliente y sus cargos (todos los meses, también los posteriores al mes pedido, que se ignoran)
    public record Grupo(Cliente cliente, List<SaldoCargo> cargos) {
    }

    public record ClienteConDeuda(Integer clienteId, String codigo, String nombres, BigDecimal deuda) {
    }

    public record Clientes(int alDia, int atrasados, ClienteConDeuda mayorDeuda) {
    }

    public static Clientes clientes(List<Grupo> grupos, YearMonth mes, LocalDate hoy, int diasTolerancia) {
        int alDia = 0;
        int atrasados = 0;
        ClienteConDeuda mayor = null;
        for (Grupo grupo : grupos) {
            Cliente cliente = grupo.cliente();
            boolean tieneCargos = false;
            BigDecimal deuda = BigDecimal.ZERO;
            for (SaldoCargo cargo : grupo.cargos()) {
                if (cargo.periodo().isAfter(mes)) {
                    continue;
                }
                tieneCargos = true;
                if (!cargo.pagado() && hoy.isAfter(CalculadoraEstadoMes.vencimiento(cliente, cargo.periodo(), diasTolerancia))) {
                    deuda = deuda.add(cargo.pendiente());
                }
            }
            if (!tieneCargos) {
                continue;
            }
            if (deuda.signum() > 0) {
                atrasados++;
                if (mayor == null || deuda.compareTo(mayor.deuda()) > 0) {
                    mayor = new ClienteConDeuda(cliente.getId(), cliente.getCodigo(), cliente.getNombres(), deuda);
                }
            } else {
                alDia++;
            }
        }
        return new Clientes(alDia, atrasados, mayor);
    }

    // Porcentaje de lo esperado que ya se cobró (0 a 100, un decimal). null si no había nada que cobrar.
    public static BigDecimal porcentajeCobranza(BigDecimal esperado, BigDecimal pendiente) {
        if (esperado == null || esperado.signum() == 0) {
            return null;
        }
        BigDecimal cobrado = esperado.subtract(pendiente).max(BigDecimal.ZERO);
        return cobrado.multiply(BigDecimal.valueOf(100)).divide(esperado, 1, RoundingMode.HALF_UP);
    }
}
