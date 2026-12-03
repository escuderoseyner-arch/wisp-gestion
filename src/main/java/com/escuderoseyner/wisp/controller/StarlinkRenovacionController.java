package com.escuderoseyner.wisp.controller;

import com.escuderoseyner.wisp.dto.RegistrarRenovacionStarlinkRequest;
import com.escuderoseyner.wisp.dto.RenovacionStarlinkResponse;
import com.escuderoseyner.wisp.service.StarlinkRenovacionService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

// Pagos del Starlink de una red (script 016). Solo ADMIN (/api/admin/**).
@RestController
@RequestMapping("/api/admin/redes/{redId}/starlink/renovaciones")
public class StarlinkRenovacionController {

    private final StarlinkRenovacionService renovacionService;

    public StarlinkRenovacionController(StarlinkRenovacionService renovacionService) {
        this.renovacionService = renovacionService;
    }

    @GetMapping
    public List<RenovacionStarlinkResponse> listar(@PathVariable Integer redId) {
        return renovacionService.listar(redId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public RenovacionStarlinkResponse registrar(@PathVariable Integer redId, @AuthenticationPrincipal Jwt jwt,
                                                @Valid @RequestBody RegistrarRenovacionStarlinkRequest request) {
        return renovacionService.registrar(redId, request, jwt.getSubject());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(@PathVariable Integer redId, @PathVariable Integer id) {
        renovacionService.eliminar(redId, id);
    }
}
