package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.MotivoAccion;
import com.escuderoseyner.wisp.repository.RedRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Revisa cada hora el castigo por morosidad (script 014): quien ya cumplió las horas de gracia
// de su aviso pasa a la velocidad de castigo, y quien quedó al día vuelve a la de su plan.
// Recalcular una red también anota cuándo empezó cada aviso. Corre al arrancar, porque en Render
// la app puede estar dormida a la hora exacta.
@Slf4j
@Component
public class CastigoTarea {

    private final RedRepository redRepository;
    private final SincronizacionService sincronizacionService;

    public CastigoTarea(RedRepository redRepository, SincronizacionService sincronizacionService) {
        this.redRepository = redRepository;
        this.sincronizacionService = sincronizacionService;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void alArrancar() {
        recalcularTodas();
    }

    @Scheduled(cron = "0 10 * * * *", zone = "America/Lima")
    public void cadaHora() {
        recalcularTodas();
    }

    // Cada red en su propia transacción: si una falla, las demás siguen
    private void recalcularTodas() {
        redRepository.findAll().forEach(red -> {
            try {
                sincronizacionService.recalcularRed(red, MotivoAccion.CAMBIO, null);
            } catch (RuntimeException e) {
                log.warn("Red {}: no se pudo revisar el castigo por morosidad: {}", red.getId(), e.getMessage());
            }
        });
    }
}
