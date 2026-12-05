package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Cuentas del panel de estadísticas. Sin base de datos ni Spring (ver EstadisticasCobranzaTest).
//
//  - Atrasado: tiene algún mes (hasta el mes pedido) con algo pendiente cuyo vencimiento ya pasó.
//    Es la misma regla del panel de inicio, así que para el mes actual coinciden.
//  - Al día: tiene cargos hasta ese mes y no está atrasado.
//  - Pagó tarde: un mes ya pagado cuyo último abono llegó después del vencimiento.
public final class EstadisticasCobranza {

    private EstadisticasCobranza() {
    }

    // Un cliente y sus cargos (todos los meses, también los posteriores al mes pedido, que se ignoran)
    public record Grupo(Cliente cliente, List<SaldoCargo> cargos) {
    }

    public record ClienteConDeuda(Integer clienteId, String codigo, String nombres, BigDecimal deuda) {
    }

    // deudores: todos los atrasados, de mayor a menor deuda
    public record Clientes(int alDia, int atrasados, List<ClienteConDeuda> deudores) {

        // Cliente con más deuda, o null si nadie está atrasado
        public ClienteConDeuda mayorDeuda() {
            return deudores.isEmpty() ? null : deudores.get(0);
        }
    }

    public static Clientes clientes(List<Grupo> grupos, YearMonth mes, LocalDate hoy, int diasTolerancia) {
        int alDia = 0;
        List<ClienteConDeuda> deudores = new ArrayList<>();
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
                deudores.add(new ClienteConDeuda(cliente.getId(), cliente.getCodigo(), cliente.getNombres(), deuda));
            } else {
                alDia++;
            }
        }
        deudores.sort(Comparator.comparing(ClienteConDeuda::deuda, Comparator.reverseOrder())
                .thenComparing(ClienteConDeuda::codigo));
        return new Clientes(alDia, deudores.size(), deudores);
    }

    // Un cargo de un mes: si está pagado, ultimoPago es la fecha del abono que lo completó (null si no hay)
    public record CargoLiquidado(Cliente cliente, YearMonth periodo, boolean pagado, LocalDate ultimoPago) {
    }

    public record Irregular(Integer clienteId, String codigo, String nombres, int mesesPagadosTarde) {
    }

    // Clientes con al menos "minimo" meses pagados tarde (completados después del vencimiento).
    // De más a menos meses tarde; a igual cantidad, por código.
    public static List<Irregular> irregulares(List<CargoLiquidado> cargos, int diasTolerancia, int minimo) {
        Map<Integer, Integer> tardes = new HashMap<>();
        Map<Integer, Cliente> clientes = new HashMap<>();
        for (CargoLiquidado cargo : cargos) {
            if (!cargo.pagado() || cargo.ultimoPago() == null) {
                continue;
            }
            LocalDate vencimiento = CalculadoraEstadoMes.vencimiento(cargo.cliente(), cargo.periodo(), diasTolerancia);
            if (!cargo.ultimoPago().isAfter(vencimiento)) {
                continue;
            }
            Integer clienteId = cargo.cliente().getId();
            clientes.put(clienteId, cargo.cliente());
            tardes.merge(clienteId, 1, Integer::sum);
        }
        return tardes.entrySet().stream()
                .filter(e -> e.getValue() >= minimo)
                .map(e -> {
                    Cliente cliente = clientes.get(e.getKey());
                    return new Irregular(cliente.getId(), cliente.getCodigo(), cliente.getNombres(), e.getValue());
                })
                .sorted(Comparator.comparingInt(Irregular::mesesPagadosTarde).reversed()
                        .thenComparing(Irregular::codigo))
                .toList();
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
