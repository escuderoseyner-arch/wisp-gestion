package com.escuderoseyner.wisp.repository;

import com.escuderoseyner.wisp.model.PagoAplicacion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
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

    // Las de los cargos de un mes, con su abono (Excel: último abono de cada cliente en ese mes)
    @Query("""
            SELECT a FROM PagoAplicacion a JOIN FETCH a.pago JOIN FETCH a.cargo
            WHERE a.cargo.periodo = :periodo
            """)
    List<PagoAplicacion> findDelPeriodo(LocalDate periodo);

    // [id del cargo, fecha del abono más nuevo que se le aplicó] de los cargos entre dos meses
    // (estadísticas: un mes pagado tarde si ese abono llegó después del vencimiento)
    @Query("""
            SELECT a.cargo.id, MAX(a.pago.fechaPago) FROM PagoAplicacion a
            WHERE a.cargo.periodo BETWEEN :desde AND :hasta
            GROUP BY a.cargo.id
            """)
    List<Object[]> findUltimoAbonoPorCargoEntre(LocalDate desde, LocalDate hasta);

    // [id del cliente, suma de lo aplicado a sus meses]
    @Query("SELECT a.pago.cliente.id, SUM(a.monto) FROM PagoAplicacion a GROUP BY a.pago.cliente.id")
    List<Object[]> findTotalAplicadoPorCliente();

    Optional<PagoAplicacion> findByPagoIdAndCargoId(Integer pagoId, Integer cargoId);

    boolean existsByCargoId(Integer cargoId);

    @Modifying
    @Query("DELETE FROM PagoAplicacion a WHERE a.pago.id = :pagoId")
    void eliminarDePago(Integer pagoId);
}
