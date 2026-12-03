package com.escuderoseyner.wisp.controller;

import com.escuderoseyner.wisp.dto.EstadisticasResponse;
import com.escuderoseyner.wisp.service.EstadisticasService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// Panel de estadísticas de cobranza. Solo ADMIN (/api/admin/**).
@RestController
@RequestMapping("/api/admin/estadisticas")
public class EstadisticasController {

    private final EstadisticasService estadisticasService;

    public EstadisticasController(EstadisticasService estadisticasService) {
        this.estadisticasService = estadisticasService;
    }

    // GET /api/admin/estadisticas?mes=2026-10&redId=2 (sin parámetros: mes actual, todas las redes)
    @GetMapping
    public EstadisticasResponse ver(@RequestParam(required = false) String mes,
                                    @RequestParam(required = false) Integer redId) {
        return estadisticasService.estadisticas(mes, redId);
    }
}
