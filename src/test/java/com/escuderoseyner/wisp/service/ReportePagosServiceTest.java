package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.EstadoCliente;
import com.escuderoseyner.wisp.model.MetodoPago;
import com.escuderoseyner.wisp.model.Pago;
import com.escuderoseyner.wisp.model.PagoAplicacion;
import com.escuderoseyner.wisp.model.Plan;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.PagoAplicacionRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// Excel de pagos: solo lee cargos y abonos, y un OPERADOR solo descarga sus redes
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReportePagosServiceTest {

    private static final int SHIAUNTO = 1;
    private static final int CUYPIRMARCA = 2;

    @Mock private ClienteRepository clienteRepository;
    @Mock private CargoRepository cargoRepository;
    @Mock private PagoRepository pagoRepository;
    @Mock private PagoAplicacionRepository aplicacionRepository;
    @Mock private RedRepository redRepository;
    @Mock private ConfiguracionService configuracionService;
    @Mock private AlcanceRedes alcanceRedes;

    @InjectMocks
    private ReportePagosService servicio;

    private Red shiaunto;
    private Red cuypirmarca;
    private Cliente ana;      // Shiaunto, paga enero, parcial febrero, debe marzo
    private Cliente beto;     // Shiaunto, retirado
    private Cliente carla;    // Cuypirmarca

    @BeforeEach
    void datos() {
        shiaunto = red(SHIAUNTO, "Shiaunto");
        cuypirmarca = red(CUYPIRMARCA, "Cuypirmarca");
        ana = cliente(10, "C-02", "Ana Prueba", shiaunto, EstadoCliente.ACTIVO);
        beto = cliente(11, "C-01", "Beto Prueba", shiaunto, EstadoCliente.RETIRADO);
        carla = cliente(12, "CP-01", "Carla Prueba", cuypirmarca, EstadoCliente.ACTIVO);

        when(configuracionService.moneda()).thenReturn("S/");
        when(configuracionService.diasTolerancia()).thenReturn(3);
        when(redRepository.findById(SHIAUNTO)).thenReturn(Optional.of(shiaunto));
        when(redRepository.findById(CUYPIRMARCA)).thenReturn(Optional.of(cuypirmarca));

        when(clienteRepository.findConCargoEntre(any(), any())).thenReturn(new ArrayList<>(List.of(ana, beto, carla)));
        when(cargoRepository.findSaldosEntre(any(), any())).thenReturn(List.of(
                saldo(1, ana, "2026-01-01", "50", "50"),
                saldo(2, ana, "2026-02-01", "50", "30"),
                saldo(3, ana, "2026-03-01", "50", "0"),
                saldo(4, beto, "2026-01-01", "40", "40"),
                saldo(5, carla, "2026-01-01", "60", "60")));
        when(pagoRepository.findRecibidosEntre(any(), any())).thenReturn(List.of(
                pago(100, ana, "2026-01-05", "80", MetodoPago.YAPE),
                pago(101, carla, "2026-01-06", "60", MetodoPago.EFECTIVO)));

        // Detalle de febrero
        LocalDate febrero = LocalDate.of(2026, 2, 1);
        when(clienteRepository.findConCargoEn(febrero)).thenReturn(List.of(ana));
        when(cargoRepository.findSaldosDelPeriodo(febrero)).thenReturn(List.<Object[]>of(saldo(2, ana, "2026-02-01", "50", "30")));
        PagoAplicacion aplicacion = new PagoAplicacion();
        aplicacion.setPago(pago(100, ana, "2026-01-05", "80", MetodoPago.YAPE));
        aplicacion.setMonto(new BigDecimal("30"));
        when(aplicacionRepository.findDelPeriodo(febrero)).thenReturn(List.of(aplicacion));
        when(pagoRepository.findTotalAbonadoPorCliente()).thenReturn(List.<Object[]>of(new Object[]{10, new BigDecimal("110.00")}));
        when(aplicacionRepository.findTotalAplicadoPorCliente()).thenReturn(List.<Object[]>of(new Object[]{10, new BigDecimal("80.00")}));
    }

    @Test
    @DisplayName("OPERADOR de Shiaunto: el Excel trae solo sus clientes, retirados al final y en gris")
    void operadorSoloSusRedes() throws Exception {
        when(alcanceRedes.actual()).thenReturn(Alcance.operador(Set.of(SHIAUNTO)));

        ReportePagosService.ArchivoExcel archivo = servicio.generar(2026, "2026-02", null);

        assertThat(archivo.nombre()).isEqualTo("pagos_shiaunto_2026.xlsx");
        try (XSSFWorkbook libro = new XSSFWorkbook(new ByteArrayInputStream(archivo.contenido()))) {
            Sheet resumen = libro.getSheet("Resumen anual");
            assertThat(texto(resumen.getRow(0), 0)).isEqualTo("Pagos 2026 · Shiaunto");
            assertThat(texto(resumen.getRow(2), 6)).isEqualTo("Enero");

            Row filaAna = resumen.getRow(3);
            assertThat(texto(filaAna, 0)).isEqualTo("C-02");
            assertThat(texto(filaAna, 6)).isEqualTo("Pagó");
            assertThat(texto(filaAna, 7)).isEqualTo("Parcial S/ 30.00");
            assertThat(texto(filaAna, 8)).isEqualTo("Pendiente");
            assertThat(texto(filaAna, 9)).isEmpty(); // abril: sin cargo
            assertThat(color(filaAna, 6)).isEqualTo("C6EFCE");
            assertThat(color(filaAna, 7)).isEqualTo("FFEB9C");
            assertThat(color(filaAna, 8)).isEqualTo("FFC7CE");

            Row filaBeto = resumen.getRow(4); // retirado: al final aunque su código va antes
            assertThat(texto(filaBeto, 0)).isEqualTo("C-01");
            assertThat(texto(filaBeto, 1)).isEqualTo("Beto Prueba (retirado)");
            assertThat(color(filaBeto, 0)).isEqualTo("E7E6E6");

            // Nada de Cuypirmarca
            for (Row fila : resumen) {
                assertThat(texto(fila, 0)).isNotEqualTo("CP-01");
            }

            // Totales: enero cobrado 50 + 40, pendiente de marzo 50; recibido en enero solo el de Ana
            Row cobrado = resumen.getRow(6);
            assertThat(texto(cobrado, 0)).isEqualTo("Total cobrado");
            assertThat(cobrado.getCell(6).getNumericCellValue()).isEqualTo(90.0);
            assertThat(cobrado.getCell(7).getNumericCellValue()).isEqualTo(30.0);
            Row pendiente = resumen.getRow(7);
            assertThat(pendiente.getCell(7).getNumericCellValue()).isEqualTo(20.0);
            assertThat(pendiente.getCell(8).getNumericCellValue()).isEqualTo(50.0);
            Row recibido = resumen.getRow(8);
            assertThat(recibido.getCell(6).getNumericCellValue()).isEqualTo(80.0);

            Sheet detalle = libro.getSheet("Detalle del mes");
            Row filaDetalle = detalle.getRow(3);
            assertThat(texto(filaDetalle, 0)).isEqualTo("C-02");
            assertThat(filaDetalle.getCell(3).getNumericCellValue()).isEqualTo(50.0);
            assertThat(filaDetalle.getCell(4).getNumericCellValue()).isEqualTo(30.0);
            assertThat(filaDetalle.getCell(5).getNumericCellValue()).isEqualTo(20.0);
            assertThat(texto(filaDetalle, 6)).isEqualTo("Vencido"); // febrero ya pasó
            assertThat(texto(filaDetalle, 7)).isEqualTo("05/01/2026");
            assertThat(texto(filaDetalle, 8)).isEqualTo("Yape");
            assertThat(filaDetalle.getCell(9).getNumericCellValue()).isEqualTo(30.0); // 110 abonado - 80 aplicado
        }
    }

    @Test
    @DisplayName("OPERADOR que pide una red que no tiene: 403 y no se consulta nada")
    void operadorOtraRed() {
        when(alcanceRedes.actual()).thenReturn(Alcance.operador(Set.of(SHIAUNTO)));

        assertThatThrownBy(() -> servicio.generar(2026, "2026-02", CUYPIRMARCA))
                .isInstanceOf(AccesoDenegadoException.class);
        verifyNoInteractions(clienteRepository, cargoRepository, pagoRepository, aplicacionRepository);
    }

    @Test
    @DisplayName("ADMIN con todas las redes: incluye las dos y el archivo se llama pagos_todas_<año>")
    void adminTodas() throws Exception {
        when(alcanceRedes.actual()).thenReturn(Alcance.admin());

        ReportePagosService.ArchivoExcel archivo = servicio.generar(2026, "2026-02", null);

        assertThat(archivo.nombre()).isEqualTo("pagos_todas_2026.xlsx");
        try (XSSFWorkbook libro = new XSSFWorkbook(new ByteArrayInputStream(archivo.contenido()))) {
            Sheet resumen = libro.getSheet("Resumen anual");
            assertThat(texto(resumen.getRow(3), 0)).isEqualTo("C-02");
            assertThat(texto(resumen.getRow(4), 0)).isEqualTo("CP-01");
            assertThat(texto(resumen.getRow(5), 0)).isEqualTo("C-01"); // retirado al final
        }
    }

    @Test
    @DisplayName("Solo lectura: no crea cargos ni aplica saldos ni guarda nada")
    void soloLectura() {
        when(alcanceRedes.actual()).thenReturn(Alcance.admin());
        servicio.generar(2026, "2026-02", SHIAUNTO);
        verify(pagoRepository, org.mockito.Mockito.never()).save(any());
        verify(cargoRepository, org.mockito.Mockito.never()).save(any());
    }

    @Test
    @DisplayName("Año o mes inválidos: mensaje claro")
    void validaciones() {
        when(alcanceRedes.actual()).thenReturn(Alcance.admin());
        assertThatThrownBy(() -> servicio.generar(1999, null, null)).isInstanceOf(ReglaNegocioException.class);
        assertThatThrownBy(() -> servicio.generar(2026, "febrero", null)).isInstanceOf(ReglaNegocioException.class);
    }

    @Test
    @DisplayName("Nombre del archivo sin tildes ni espacios")
    void nombreArchivo() {
        assertThat(ReportePagosService.nombreArchivo("Cuypirmarca Alta", 2026)).isEqualTo("pagos_cuypirmarca_alta_2026.xlsx");
        assertThat(ReportePagosService.nombreArchivo("Señal Ñuñoa", 2025)).isEqualTo("pagos_senal_nunoa_2025.xlsx");
        assertThat(ReportePagosService.nombreArchivo("///", 2025)).isEqualTo("pagos_red_2025.xlsx");
    }

    // ---------- Ayudas ----------

    private static String texto(Row fila, int columna) {
        return fila == null || fila.getCell(columna) == null ? "" : fila.getCell(columna).getStringCellValue();
    }

    private static String color(Row fila, int columna) {
        XSSFCellStyle estilo = (XSSFCellStyle) fila.getCell(columna).getCellStyle();
        return estilo.getFillForegroundXSSFColor().getARGBHex().substring(2);
    }

    private static Red red(int id, String nombre) {
        Red red = new Red();
        red.setId(id);
        red.setNombre(nombre);
        return red;
    }

    private static Cliente cliente(int id, String codigo, String nombre, Red red, EstadoCliente estado) {
        Plan plan = new Plan();
        plan.setNombre("Plan 10");
        plan.setPrecio(new BigDecimal("50.00"));
        Cliente c = new Cliente();
        c.setId(id);
        c.setCodigo(codigo);
        c.setNombres(nombre);
        c.setRed(red);
        c.setPlan(plan);
        c.setDiaPago(5);
        c.setFechaInicio(LocalDate.of(2025, 1, 1));
        c.setEstado(estado);
        return c;
    }

    private static Object[] saldo(int cargoId, Cliente cliente, String periodo, String monto, String abonado) {
        return new Object[]{cargoId, cliente.getId(), LocalDate.parse(periodo), new BigDecimal(monto),
                BigDecimal.ZERO, new BigDecimal(abonado)};
    }

    private static Pago pago(int id, Cliente cliente, String fecha, String monto, MetodoPago metodo) {
        Pago p = new Pago();
        p.setId(id);
        p.setCliente(cliente);
        p.setFechaPago(LocalDate.parse(fecha));
        p.setMonto(new BigDecimal(monto));
        p.setMetodo(metodo);
        return p;
    }
}
