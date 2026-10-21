package com.escuderoseyner.wisp.repository;

import com.escuderoseyner.wisp.model.CargoAjuste;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface CargoAjusteRepository extends JpaRepository<CargoAjuste, Integer> {

    // Los ajustes de un cliente con el admin que los hizo, en el orden en que se hicieron
    @Query("""
            SELECT a FROM CargoAjuste a JOIN FETCH a.cargo JOIN FETCH a.usuario
            WHERE a.cargo.cliente.id = :clienteId
            ORDER BY a.id
            """)
    List<CargoAjuste> findDeCliente(Integer clienteId);

    boolean existsByCargoId(Integer cargoId);
}
