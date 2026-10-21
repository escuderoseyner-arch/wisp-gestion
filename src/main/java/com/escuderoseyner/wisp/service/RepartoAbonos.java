package com.escuderoseyner.wisp.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

// Reglas de cargos y abonos. Sin base de datos ni Spring: recibe todo lo que necesita,
// así se puede probar sola (ver RepartoAbonosTest).
//
//  - Un abono se aplica al mes más antiguo con pendiente; si sobra, al siguiente.
//  - Lo que sobra después de cubrir todo queda como SALDO A FAVOR y se aplica solo
//    cuando aparece un cargo nuevo (o un ajuste sube un mes).
//  - Si un ajuste baja un mes por debajo de lo abonado, lo abonado de más se devuelve
//    (primero lo del abono más nuevo) y vuelve a repartirse.
public final class RepartoAbonos {

    private static final DateTimeFormatter MES = DateTimeFormatter.ofPattern("MMMM", Locale.forLanguageTag("es"));
    private static final DateTimeFormatter MES_Y_ANIO =
            DateTimeFormatter.ofPattern("MMMM 'de' yyyy", Locale.forLanguageTag("es"));

    // Un abono con lo que todavía no se aplicó a ningún mes
    public record Abono(Integer pagoId, BigDecimal disponible) {
    }

    public record Aplicacion(Integer pagoId, Integer cargoId, YearMonth periodo, BigDecimal monto) {
    }

    // Una aplicación que ya está guardada
    public record Existente(Integer aplicacionId, Integer pagoId, BigDecimal monto) {
    }

    // nuevoMonto 0 = se borra la aplicación
    public record Devolucion(Integer aplicacionId, BigDecimal nuevoMonto) {
    }

    private RepartoAbonos() {
    }

    // abonos: del más antiguo al más nuevo. Los cargos se ordenan aquí por mes.
    public static List<Aplicacion> repartir(List<Abono> abonos, List<SaldoCargo> cargos) {
        List<SaldoCargo> pendientes = cargos.stream()
                .filter(c -> !c.pagado())
                .sorted(Comparator.comparing(SaldoCargo::periodo))
                .toList();
        List<Aplicacion> aplicaciones = new ArrayList<>();
        int i = 0;
        BigDecimal faltaDelCargo = pendientes.isEmpty() ? BigDecimal.ZERO : pendientes.get(0).pendiente();
        for (Abono abono : abonos) {
            BigDecimal queda = abono.disponible();
            while (queda.signum() > 0 && i < pendientes.size()) {
                SaldoCargo cargo = pendientes.get(i);
                BigDecimal aplica = queda.min(faltaDelCargo);
                aplicaciones.add(new Aplicacion(abono.pagoId(), cargo.cargoId(), cargo.periodo(), aplica));
                queda = queda.subtract(aplica);
                faltaDelCargo = faltaDelCargo.subtract(aplica);
                if (faltaDelCargo.signum() == 0) {
                    i++;
                    faltaDelCargo = i < pendientes.size() ? pendientes.get(i).pendiente() : BigDecimal.ZERO;
                }
            }
        }
        return aplicaciones;
    }

    // Lo que sigue sin aplicarse después del reparto = saldo a favor
    public static BigDecimal sobrante(List<Abono> abonos, List<Aplicacion> aplicaciones) {
        BigDecimal disponible = abonos.stream().map(Abono::disponible).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal aplicado = aplicaciones.stream().map(Aplicacion::monto).reduce(BigDecimal.ZERO, BigDecimal::add);
        return disponible.subtract(aplicado);
    }

    // Devuelve "exceso" de las aplicaciones de un cargo. existentes: la más nueva primero.
    public static List<Devolucion> devolver(List<Existente> existentes, BigDecimal exceso) {
        List<Devolucion> devoluciones = new ArrayList<>();
        BigDecimal falta = exceso;
        for (Existente e : existentes) {
            if (falta.signum() <= 0) {
                break;
            }
            BigDecimal quita = falta.min(e.monto());
            devoluciones.add(new Devolucion(e.aplicacionId(), e.monto().subtract(quita)));
            falta = falta.subtract(quita);
        }
        return devoluciones;
    }

    // "Cubre octubre completo y S/ 21.00 de noviembre." (+ "Quedan S/ 5.00 a favor.")
    // cargos: el estado ANTES de este abono, para saber si cada mes queda completo.
    public static String texto(List<Aplicacion> aplicaciones, List<SaldoCargo> cargos, BigDecimal sobrante,
                               String moneda, YearMonth actual) {
        List<String> partes = new ArrayList<>();
        for (Aplicacion a : aplicaciones) {
            BigDecimal pendienteAntes = cargos.stream()
                    .filter(c -> c.cargoId().equals(a.cargoId()))
                    .findFirst()
                    .map(SaldoCargo::pendiente)
                    .orElse(a.monto());
            String mes = nombreMes(a.periodo(), actual);
            partes.add(a.monto().compareTo(pendienteAntes) >= 0
                    ? mes + " completo"
                    : dinero(moneda, a.monto()) + " de " + mes);
        }
        String aFavor = dinero(moneda, sobrante) + " a favor";
        if (partes.isEmpty()) {
            return "No tiene meses pendientes: queda" + (sobrante.signum() > 0 ? " " + aFavor : " todo a favor") + ".";
        }
        String texto = "Cubre " + unir(partes) + ".";
        return sobrante.signum() > 0 ? texto + " Quedan " + aFavor + "." : texto;
    }

    // El año solo si no es el actual: "octubre", "enero de 2027"
    public static String nombreMes(YearMonth mes, YearMonth actual) {
        return mes.format(mes.getYear() == actual.getYear() ? MES : MES_Y_ANIO);
    }

    private static String dinero(String moneda, BigDecimal monto) {
        return moneda + " " + monto.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    // "a", "a y b", "a, b y c"
    private static String unir(List<String> partes) {
        if (partes.size() == 1) {
            return partes.get(0);
        }
        return String.join(", ", partes.subList(0, partes.size() - 1)) + " y " + partes.get(partes.size() - 1);
    }
}
