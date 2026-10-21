package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

// Crea el cargo de cada mes con el precio del plan de ese momento. Corre cada hora y al arrancar,
// porque en Render la app se duerme y puede no estar despierta justo el día 1.
// Al arrancar revisa a TODOS los clientes (también aplica saldos a favor que hayan quedado sin aplicar).
@Slf4j
@Component
public class CargoTarea {

    private final CargoService cargoService;
    private final ClienteRepository clienteRepository;

    public CargoTarea(CargoService cargoService, ClienteRepository clienteRepository) {
        this.cargoService = cargoService;
        this.clienteRepository = clienteRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void alArrancar() {
        sincronizar(clienteRepository.findAll().stream().map(Cliente::getId).toList());
    }

    @Scheduled(cron = "0 1 * * * *", zone = "America/Lima")
    public void cadaHora() {
        sincronizar(cargoService.clientesPorPonerAlDia());
    }

    // Cada cliente en su propia transacción: si uno falla, los demás siguen
    private void sincronizar(List<Integer> clientes) {
        for (Integer id : clientes) {
            try {
                cargoService.sincronizar(id);
            } catch (RuntimeException e) {
                log.warn("Cliente {}: no se pudieron generar sus cargos: {}", id, e.getMessage());
            }
        }
    }
}
