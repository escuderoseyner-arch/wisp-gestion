package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.EstadoMes;
import com.escuderoseyner.wisp.model.MetodoPago;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Arma el Excel de pagos (.xlsx) a partir de datos ya calculados. Sin base de datos ni Spring:
// así se puede probar solo (ver ExcelPagosTest). Los datos los junta ReportePagosService.
// Los textos van como celdas de texto (nunca fórmulas): un nombre como "=1+1" no se ejecuta.
public final class ExcelPagos {

    private static final Locale ES = Locale.of("es", "PE");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    // Colores de las celdas de cada mes (los mismos tonos que usa Excel en "formato condicional")
    private static final String VERDE = "C6EFCE", VERDE_TEXTO = "006100";
    private static final String AMARILLO = "FFEB9C", AMARILLO_TEXTO = "9C5700";
    private static final String ROJO = "FFC7CE", ROJO_TEXTO = "9C0006";
    private static final String GRIS = "E7E6E6", GRIS_TEXTO = "7F7F7F";
    private static final String CABECERA = "D9E1F2";

    private ExcelPagos() {
    }

    // ---------- Datos ----------

    // Un mes de un cliente: lo que debe (con ajustes), lo abonado a ese mes y lo que falta
    public record CeldaMes(BigDecimal total, BigDecimal abonado, BigDecimal pendiente) {
    }

    // meses: 1 = enero ... 12 = diciembre. Un mes sin cargo no está en el mapa (no era cliente).
    public record FilaAnual(String codigo, String nombre, String red, String plan, BigDecimal precio,
                            Integer diaPago, boolean retirado, Map<Integer, CeldaMes> meses) {
    }

    public record FilaDetalle(String codigo, String nombre, String red, BigDecimal cargo, BigDecimal abonado,
                              BigDecimal pendiente, EstadoMes estado, LocalDate fechaUltimoAbono,
                              MetodoPago metodoUltimoAbono, BigDecimal saldoAFavor, boolean retirado) {
    }

    // recibidoPorMes: abonos recibidos cada mes (como en la Caja), 1 = enero
    public record Datos(int anio, String moneda, String nombreRed, YearMonth mesDetalle,
                        List<FilaAnual> filas, Map<Integer, BigDecimal> recibidoPorMes,
                        List<FilaDetalle> detalle) {
    }

    // ---------- Textos (públicos para los tests) ----------

    // "Pagó", "Parcial S/ 30.00" (lo abonado), "Pendiente", o "" si ese mes no era cliente
    public static String textoMes(CeldaMes celda, String moneda) {
        if (celda == null) {
            return "";
        }
        if (celda.pendiente().signum() == 0) {
            return "Pagó";
        }
        if (celda.abonado().signum() > 0) {
            return "Parcial " + moneda + " " + dosDecimales(celda.abonado());
        }
        return "Pendiente";
    }

    public static String textoEstado(EstadoMes estado) {
        return switch (estado) {
            case PAGADO -> "Pagado";
            case PENDIENTE -> "Pendiente";
            case VENCIDO -> "Vencido";
            case NO_APLICA -> "";
        };
    }

    public static String nombreMes(int mes) {
        String nombre = java.time.Month.of(mes).getDisplayName(TextStyle.FULL, ES);
        return Character.toUpperCase(nombre.charAt(0)) + nombre.substring(1);
    }

    // ---------- Libro ----------

    public static byte[] generar(Datos datos) {
        try (XSSFWorkbook libro = new XSSFWorkbook(); ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            Estilos estilos = new Estilos(libro, datos.moneda());
            hojaResumen(libro, estilos, datos);
            hojaDetalle(libro, estilos, datos);
            libro.write(salida);
            return salida.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo generar el Excel.", e);
        }
    }

    private static void hojaResumen(XSSFWorkbook libro, Estilos e, Datos datos) {
        Sheet hoja = libro.createSheet("Resumen anual");
        String[] fijas = {"Código", "Nombre", "Red", "Plan", "Precio", "Día de pago"};
        int columnas = fijas.length + 12;

        titulo(hoja, e, "Pagos " + datos.anio() + " · " + datos.nombreRed(), columnas);

        Row cabecera = hoja.createRow(2);
        for (int i = 0; i < fijas.length; i++) {
            texto(cabecera, i, fijas[i], e.cabecera);
        }
        for (int mes = 1; mes <= 12; mes++) {
            texto(cabecera, fijas.length + mes - 1, nombreMes(mes), e.cabecera);
        }

        int numeroFila = 3;
        BigDecimal[] cobrado = ceros();
        BigDecimal[] pendiente = ceros();
        for (FilaAnual f : datos.filas()) {
            Row fila = hoja.createRow(numeroFila++);
            CellStyle base = f.retirado() ? e.retirado : e.normal;
            texto(fila, 0, f.codigo(), base);
            texto(fila, 1, f.retirado() ? f.nombre() + " (retirado)" : f.nombre(), base);
            texto(fila, 2, f.red(), base);
            texto(fila, 3, f.plan(), base);
            dinero(fila, 4, f.precio(), f.retirado() ? e.dineroRetirado : e.dinero);
            numero(fila, 5, f.diaPago(), f.retirado() ? e.centroRetirado : e.centro);
            for (int mes = 1; mes <= 12; mes++) {
                CeldaMes celda = f.meses().get(mes);
                texto(fila, fijas.length + mes - 1, textoMes(celda, datos.moneda()), estiloMes(e, celda, f.retirado()));
                if (celda != null) {
                    cobrado[mes - 1] = cobrado[mes - 1].add(celda.abonado().min(celda.total()));
                    pendiente[mes - 1] = pendiente[mes - 1].add(celda.pendiente());
                }
            }
        }
        if (datos.filas().isEmpty()) {
            texto(hoja.createRow(numeroFila++), 0, "No hay clientes con cargos en " + datos.anio() + ".", e.normal);
        }

        numeroFila++;
        filaTotal(hoja, e, numeroFila++, "Total cobrado", "Abonado a los cargos de cada mes", cobrado, fijas.length);
        filaTotal(hoja, e, numeroFila++, "Total pendiente", "Lo que aún falta de cada mes", pendiente, fijas.length);
        BigDecimal[] recibido = ceros();
        datos.recibidoPorMes().forEach((mes, monto) -> recibido[mes - 1] = monto);
        filaTotal(hoja, e, numeroFila, "Recibido en el mes", "Abonos recibidos ese mes (como en la Caja)",
                recibido, fijas.length);

        int[] anchos = {10, 32, 14, 18, 11, 8};
        for (int i = 0; i < anchos.length; i++) {
            hoja.setColumnWidth(i, anchos[i] * 256);
        }
        for (int i = fijas.length; i < columnas; i++) {
            hoja.setColumnWidth(i, 16 * 256);
        }
        hoja.createFreezePane(2, 3);
        if (!datos.filas().isEmpty()) {
            hoja.setAutoFilter(new CellRangeAddress(2, 2 + datos.filas().size(), 0, columnas - 1));
        }
    }

    private static void hojaDetalle(XSSFWorkbook libro, Estilos e, Datos datos) {
        Sheet hoja = libro.createSheet("Detalle del mes");
        String[] columnas = {"Código", "Nombre", "Red", "Cargo", "Abonado", "Pendiente", "Estado",
                "Último abono", "Método", "Saldo a favor (hoy)"};
        YearMonth mes = datos.mesDetalle();
        titulo(hoja, e, "Detalle de " + nombreMes(mes.getMonthValue()).toLowerCase(ES) + " " + mes.getYear()
                + " · " + datos.nombreRed(), columnas.length);

        Row cabecera = hoja.createRow(2);
        for (int i = 0; i < columnas.length; i++) {
            texto(cabecera, i, columnas[i], e.cabecera);
        }

        int numeroFila = 3;
        BigDecimal cargo = BigDecimal.ZERO, abonado = BigDecimal.ZERO, pendiente = BigDecimal.ZERO;
        for (FilaDetalle f : datos.detalle()) {
            Row fila = hoja.createRow(numeroFila++);
            CellStyle base = f.retirado() ? e.retirado : e.normal;
            CellStyle plata = f.retirado() ? e.dineroRetirado : e.dinero;
            texto(fila, 0, f.codigo(), base);
            texto(fila, 1, f.retirado() ? f.nombre() + " (retirado)" : f.nombre(), base);
            texto(fila, 2, f.red(), base);
            dinero(fila, 3, f.cargo(), plata);
            dinero(fila, 4, f.abonado(), plata);
            dinero(fila, 5, f.pendiente(), plata);
            texto(fila, 6, textoEstado(f.estado()), switch (f.estado()) {
                case PAGADO -> e.verde;
                case PENDIENTE -> e.amarillo;
                case VENCIDO -> e.rojo;
                case NO_APLICA -> base;
            });
            texto(fila, 7, f.fechaUltimoAbono() == null ? "" : f.fechaUltimoAbono().format(FECHA), e.centro);
            texto(fila, 8, f.metodoUltimoAbono() == null ? "" : nombreMetodo(f.metodoUltimoAbono()), base);
            dinero(fila, 9, f.saldoAFavor(), plata);
            cargo = cargo.add(f.cargo());
            abonado = abonado.add(f.abonado());
            pendiente = pendiente.add(f.pendiente());
        }
        if (datos.detalle().isEmpty()) {
            texto(hoja.createRow(numeroFila++), 0, "No hay clientes con cargo en este mes.", e.normal);
        } else {
            Row total = hoja.createRow(numeroFila + 1);
            texto(total, 0, "Total", e.total);
            texto(total, 1, "", e.total);
            texto(total, 2, "", e.total);
            dinero(total, 3, cargo, e.dineroTotal);
            dinero(total, 4, abonado, e.dineroTotal);
            dinero(total, 5, pendiente, e.dineroTotal);
        }

        int[] anchos = {10, 32, 14, 12, 12, 12, 12, 13, 15, 18};
        for (int i = 0; i < anchos.length; i++) {
            hoja.setColumnWidth(i, anchos[i] * 256);
        }
        hoja.createFreezePane(2, 3);
        if (!datos.detalle().isEmpty()) {
            hoja.setAutoFilter(new CellRangeAddress(2, 2 + datos.detalle().size(), 0, columnas.length - 1));
        }
    }

    // ---------- Ayudas ----------

    private static CellStyle estiloMes(Estilos e, CeldaMes celda, boolean retirado) {
        if (celda == null) {
            return retirado ? e.retirado : e.normal;
        }
        if (celda.pendiente().signum() == 0) {
            return e.verde;
        }
        return celda.abonado().signum() > 0 ? e.amarillo : e.rojo;
    }

    private static void titulo(Sheet hoja, Estilos e, String texto, int columnas) {
        Row fila = hoja.createRow(0);
        texto(fila, 0, texto, e.titulo);
        hoja.addMergedRegion(new CellRangeAddress(0, 0, 0, Math.min(columnas, 8) - 1));
    }

    private static void filaTotal(Sheet hoja, Estilos e, int numeroFila, String etiqueta, String nota,
                                  BigDecimal[] montos, int primeraColumna) {
        Row fila = hoja.createRow(numeroFila);
        texto(fila, 0, etiqueta, e.total);
        texto(fila, 1, nota, e.nota);
        for (int mes = 1; mes <= 12; mes++) {
            dinero(fila, primeraColumna + mes - 1, montos[mes - 1], e.dineroTotal);
        }
    }

    private static void texto(Row fila, int columna, String valor, CellStyle estilo) {
        Cell celda = fila.createCell(columna);
        celda.setCellValue(valor == null ? "" : valor);
        celda.setCellStyle(estilo);
    }

    private static void dinero(Row fila, int columna, BigDecimal valor, CellStyle estilo) {
        Cell celda = fila.createCell(columna);
        celda.setCellValue((valor == null ? BigDecimal.ZERO : valor).setScale(2, RoundingMode.HALF_UP).doubleValue());
        celda.setCellStyle(estilo);
    }

    private static void numero(Row fila, int columna, Integer valor, CellStyle estilo) {
        Cell celda = fila.createCell(columna);
        if (valor != null) {
            celda.setCellValue(valor);
        }
        celda.setCellStyle(estilo);
    }

    private static BigDecimal[] ceros() {
        BigDecimal[] montos = new BigDecimal[12];
        java.util.Arrays.fill(montos, BigDecimal.ZERO);
        return montos;
    }

    private static String dosDecimales(BigDecimal monto) {
        return monto.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String nombreMetodo(MetodoPago metodo) {
        return switch (metodo) {
            case YAPE -> "Yape";
            case PLIN -> "Plin";
            case TRANSFERENCIA -> "Transferencia";
            case EFECTIVO -> "Efectivo";
            case OTRO -> "Otro";
        };
    }

    // Un libro admite pocos estilos: se crean una vez y se reusan en todas las celdas
    private static final class Estilos {
        final CellStyle titulo, cabecera, normal, centro, dinero, total, nota, dineroTotal;
        final CellStyle verde, amarillo, rojo, retirado, centroRetirado, dineroRetirado;

        Estilos(XSSFWorkbook libro, String moneda) {
            // Formato "S/ 1,234.50": la moneda va entre comillas (se quitan las comillas que traiga)
            short formatoDinero = libro.createDataFormat()
                    .getFormat("\"" + moneda.replace("\"", "") + " \"#,##0.00");

            titulo = estilo(libro, null, null, true, 14);
            cabecera = conBorde(estilo(libro, CABECERA, null, true, 11));
            cabecera.setAlignment(HorizontalAlignment.CENTER);
            cabecera.setWrapText(true);
            normal = conBorde(estilo(libro, null, null, false, 11));
            centro = conBorde(estilo(libro, null, null, false, 11));
            centro.setAlignment(HorizontalAlignment.CENTER);
            dinero = conBorde(estilo(libro, null, null, false, 11));
            dinero.setDataFormat(formatoDinero);
            total = estilo(libro, null, null, true, 11);
            nota = estilo(libro, null, GRIS_TEXTO, false, 9);
            dineroTotal = estilo(libro, null, null, true, 11);
            dineroTotal.setDataFormat(formatoDinero);
            dineroTotal.setBorderTop(BorderStyle.THIN);

            verde = centrado(conBorde(estilo(libro, VERDE, VERDE_TEXTO, false, 11)));
            amarillo = centrado(conBorde(estilo(libro, AMARILLO, AMARILLO_TEXTO, false, 11)));
            rojo = centrado(conBorde(estilo(libro, ROJO, ROJO_TEXTO, false, 11)));
            retirado = conBorde(estilo(libro, GRIS, GRIS_TEXTO, false, 11));
            centroRetirado = centrado(conBorde(estilo(libro, GRIS, GRIS_TEXTO, false, 11)));
            dineroRetirado = conBorde(estilo(libro, GRIS, GRIS_TEXTO, false, 11));
            dineroRetirado.setDataFormat(formatoDinero);
        }

        private static XSSFCellStyle estilo(XSSFWorkbook libro, String fondo, String colorTexto, boolean negrita,
                                            int tamano) {
            XSSFCellStyle estilo = libro.createCellStyle();
            XSSFFont fuente = libro.createFont();
            fuente.setBold(negrita);
            fuente.setFontHeightInPoints((short) tamano);
            if (colorTexto != null) {
                fuente.setColor(color(colorTexto));
            }
            estilo.setFont(fuente);
            if (fondo != null) {
                estilo.setFillForegroundColor(color(fondo));
                estilo.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            }
            return estilo;
        }

        private static CellStyle conBorde(CellStyle estilo) {
            estilo.setBorderTop(BorderStyle.THIN);
            estilo.setBorderBottom(BorderStyle.THIN);
            estilo.setBorderLeft(BorderStyle.THIN);
            estilo.setBorderRight(BorderStyle.THIN);
            return estilo;
        }

        private static CellStyle centrado(CellStyle estilo) {
            estilo.setAlignment(HorizontalAlignment.CENTER);
            return estilo;
        }

        private static XSSFColor color(String hex) {
            return new XSSFColor(java.util.HexFormat.of().parseHex(hex), null);
        }
    }
}
