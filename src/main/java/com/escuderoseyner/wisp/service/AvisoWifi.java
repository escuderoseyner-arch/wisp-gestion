package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

// Reglas del aviso de pago por Wi-Fi. Sin base de datos ni Spring: recibe todo lo que necesita,
// así se puede probar sola (ver AvisoWifiTest).
//
//  - Aviso SUAVE: tiene un mes con algo pendiente y ya llegó su día de pago.
//  - Aviso VENCIDO: además, ese mes ya pasó el día de pago + los días de tolerancia.
//  - "Entendido" lo saca del aviso hasta mañana a las 8:00.
//  - Las IP terminadas en .1 a .10 (MikroTik e infraestructura) nunca reciben aviso.
public final class AvisoWifi {

    public enum Etapa { NINGUNA, SUAVE, VENCIDO }

    // .1 a .10 son del MikroTik y la infraestructura
    public static final int ULTIMO_OCTETO_INFRAESTRUCTURA = 10;
    // Después de "Entendido", el aviso vuelve al día siguiente a esta hora
    public static final LocalTime HORA_VUELVE = LocalTime.of(8, 0);

    private AvisoWifi() {
    }

    // false si la IP termina en .1 a .10 o no es una IPv4 (acepta "192.168.10.25" o "192.168.10.25/32")
    public static boolean ipPermitida(String ip) {
        if (ip == null) {
            return false;
        }
        String sinMascara = ip.trim().replace("/32", "");
        String[] partes = sinMascara.split("\\.");
        if (partes.length != 4) {
            return false;
        }
        try {
            int ultimo = Integer.parseInt(partes[3]);
            return ultimo > ULTIMO_OCTETO_INFRAESTRUCTURA && ultimo <= 255;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    // Meses con algo pendiente cuyo día de pago ya llegó, del más antiguo al más reciente.
    // pendientes: lo que falta pagar de cada mes con cargo (ver agruparPendientes).
    public static List<YearMonth> mesesEnAviso(Cliente cliente, Map<YearMonth, BigDecimal> pendientes, LocalDate hoy) {
        if (cliente.getDiaPago() == null) {
            return new ArrayList<>();
        }
        return pendientes.entrySet().stream()
                .filter(e -> e.getValue().signum() > 0)
                .map(Map.Entry::getKey)
                .filter(m -> !hoy.isBefore(m.atDay(cliente.getDiaPago())))
                .sorted()
                .collect(Collectors.toCollection(ArrayList::new));
    }

    // Lo que falta pagar de esos meses (el {monto} del aviso)
    public static BigDecimal montoEnAviso(Map<YearMonth, BigDecimal> pendientes, List<YearMonth> meses) {
        return meses.stream().map(m -> pendientes.getOrDefault(m, BigDecimal.ZERO)).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public static Etapa etapa(Cliente cliente, Map<YearMonth, BigDecimal> pendientes, int diasTolerancia, LocalDate hoy) {
        List<YearMonth> meses = mesesEnAviso(cliente, pendientes, hoy);
        if (meses.isEmpty()) {
            return Etapa.NINGUNA;
        }
        boolean vencido = meses.stream()
                .anyMatch(m -> hoy.isAfter(CalculadoraEstadoMes.vencimiento(cliente, m, diasTolerancia)));
        return vencido ? Etapa.VENCIDO : Etapa.SUAVE;
    }

    // ¿Tocó "Entendido" y todavía no llega la hora de volver a mostrarle el aviso?
    public static boolean pospuesto(Cliente cliente, LocalDateTime ahora) {
        return cliente.getAvisoPospuestoHasta() != null && ahora.isBefore(cliente.getAvisoPospuestoHasta());
    }

    // Filas "saldos" de CargoRepository -> lo pendiente de cada mes de cada cliente (solo meses con algo pendiente)
    public static Map<Integer, Map<YearMonth, BigDecimal>> agruparPendientes(List<Object[]> filas) {
        Map<Integer, Map<YearMonth, BigDecimal>> pendientes = new HashMap<>();
        for (Object[] fila : filas) {
            SaldoCargo s = SaldoCargo.de(fila);
            if (!s.pagado()) {
                pendientes.computeIfAbsent(s.clienteId(), id -> new HashMap<>()).put(s.periodo(), s.pendiente());
            }
        }
        return pendientes;
    }

    // Mañana a las 8:00 (si lo toca a las 23:50, no vuelve a medianoche)
    public static LocalDateTime pospuestoHasta(LocalDateTime ahora) {
        return ahora.toLocalDate().plusDays(1).atTime(HORA_VUELVE);
    }
}
