package com.escuderoseyner.wisp.repository;

import com.escuderoseyner.wisp.model.PagoAplicacion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface PagoAplicacionRepository extends JpaRepository<PagoAplicacion, Integer> {

    // Todas las de un cliente con su cargo (para mostrar a qué meses fue cada abono)
    @Query("""
            SELECT a FROM PagoAplicacion a JOIN FETCH a.cargo
            WHERE a.pago.cliente.id = :clienteId
            ORDER BY a.cargo.periodo
            """)
    List<PagoAplicacion> findDeCliente(Integer clienteId);

    // Las de un cargo, la del abono más nuevo primero (para devolver lo abonado de más)
    @Query("""
            SELECT a FROM PagoAplicacion a JOIN a.pago p
            WHERE a.cargo.id = :cargoId
            ORDER BY p.fechaPago DESC, p.id DESC
            """)
    List<PagoAplicacion> findDeCargoMasNuevaPrimero(Integer cargoId);

    Optional<PagoAplicacion> findByPagoIdAndCargoId(Integer pagoId, Integer cargoId);

    boolean existsByCargoId(Integer cargoId);

    @Modifying
    @Query("DELETE FROM PagoAplicacion a WHERE a.pago.id = :pagoId")
    void eliminarDePago(Integer pagoId);
}
