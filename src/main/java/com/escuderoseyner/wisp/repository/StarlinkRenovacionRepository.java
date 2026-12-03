package com.escuderoseyner.wisp.repository;

import com.escuderoseyner.wisp.model.StarlinkRenovacion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface StarlinkRenovacionRepository extends JpaRepository<StarlinkRenovacion, Integer> {

    List<StarlinkRenovacion> findByRedIdOrderByPeriodoDesc(Integer redId);

    Optional<StarlinkRenovacion> findByRedIdAndPeriodo(Integer redId, LocalDate periodo);

    Optional<StarlinkRenovacion> findByIdAndRedId(Integer id, Integer redId);
}
