package com.escuderoseyner.wisp.controller;

import com.escuderoseyner.wisp.dto.AjusteRequest;
import com.escuderoseyner.wisp.dto.EstadoCuentaResponse;
import com.escuderoseyner.wisp.dto.RegistrarPagoRequest;
import com.escuderoseyner.wisp.dto.ResumenMesResponse;
import com.escuderoseyner.wisp.dto.SimulacionPagoResponse;
import com.escuderoseyner.wisp.dto.SimularPagoRequest;
import com.escuderoseyner.wisp.service.PagoService;
import com.escuderoseyner.wisp.service.ReportePagosService;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

@RestController
@RequestMapping("/api/admin/pagos") // el OPERADOR solo ve, simula y registra abonos (ver SecurityConfig)
public class PagoController {

    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final PagoService pagoService;
    private final ReportePagosService reportePagosService;

    public PagoController(PagoService pagoService, ReportePagosService reportePagosService) {
        this.pagoService = pagoService;
        this.reportePagosService = reportePagosService;
    }

    // GET /api/admin/pagos/mes?periodo=2026-10&redId=1  (sin periodo: el mes actual; sin redId: todas sus redes)
    @GetMapping("/mes")
    public ResumenMesResponse resumenDelMes(@RequestParam(required = false) String periodo,
                                            @RequestParam(required = false) Integer redId) {
        return pagoService.resumenDelMes(periodo, redId);
    }

    // GET /api/admin/pagos/excel?anio=2026&mes=2026-10&redId=1  -> pagos_<red>_2026.xlsx (solo lectura)
    @GetMapping("/excel")
    public ResponseEntity<byte[]> excel(@RequestParam(required = false) Integer anio,
                                        @RequestParam(required = false) String mes,
                                        @RequestParam(required = false) Integer redId) {
        ReportePagosService.ArchivoExcel archivo = reportePagosService.generar(anio, mes, redId);
        return ResponseEntity.ok()
                .contentType(XLSX)
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(archivo.nombre(), StandardCharsets.UTF_8).build().toString())
                .body(archivo.contenido());
    }

    @GetMapping("/cliente/{clienteId}")
    public EstadoCuentaResponse estadoDeCuenta(@PathVariable Integer clienteId) {
        return pagoService.estadoDeCuentaParaPersonal(clienteId);
    }

    // Antes de guardar: cómo se repartiría el monto ("Cubre octubre completo y S/ 21.00 de noviembre")
    @PostMapping("/simular")
    public SimulacionPagoResponse simular(@Valid @RequestBody SimularPagoRequest request) {
        return pagoService.simular(request);
    }

    // registrado_por = el admin del token, nunca un dato enviado por el navegador
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public EstadoCuentaResponse registrar(@AuthenticationPrincipal Jwt jwt,
                                          @Valid @RequestBody RegistrarPagoRequest request) {
        return pagoService.registrar(request, jwt.getSubject());
    }

    // Ajuste o descuento de un mes: solo ADMIN (ver SecurityConfig), con motivo obligatorio
    @PostMapping("/cargos/{cargoId}/ajustes")
    @ResponseStatus(HttpStatus.CREATED)
    public EstadoCuentaResponse ajustar(@AuthenticationPrincipal Jwt jwt, @PathVariable Integer cargoId,
                                        @Valid @RequestBody AjusteRequest request) {
        return pagoService.ajustar(cargoId, request, jwt.getSubject());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable Integer id) {
        pagoService.eliminar(id);
    }
}
