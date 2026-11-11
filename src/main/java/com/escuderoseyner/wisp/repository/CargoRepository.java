package com.escuderoseyner.wisp.repository;

import com.escuderoseyner.wisp.model.Cargo;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;

// Las consultas "saldos" devuelven filas [id, id del cliente, periodo, monto, ajustes, abonado]
// que se convierten con SaldoCargo.de.
public interface CargoRepository extends JpaRepository<Cargo, Integer> {

    String SALDOS = """
            SELECT c.id, c.cliente.id, c.periodo, c.monto,
                   (SELECT COALESCE(SUM(a.monto), 0) FROM CargoAjuste a WHERE a.cargo.id = c.id),
                   (SELECT COALESCE(SUM(p.monto), 0) FROM PagoAplicacion p WHERE p.cargo.id = c.id)
            FROM Cargo c
            """;

    @Query(SALDOS + " WHERE c.cliente.id = :clienteId ORDER BY c.periodo")
    List<Object[]> findSaldosDeCliente(Integer clienteId);

    @Query(SALDOS + " WHERE c.periodo = :periodo")
    List<Object[]> findSaldosDelPeriodo(LocalDate periodo);

    // Los de un rango de meses (Excel de pagos de un año)
    @Query(SALDOS + " WHERE c.periodo BETWEEN :desde AND :hasta")
    List<Object[]> findSaldosEntre(LocalDate desde, LocalDate hasta);

    // Todos (panel): son pocos clientes por pocos meses
    @Query(SALDOS)
    List<Object[]> findSaldos();

    // Solo los de una red (aviso por Wi-Fi)
    @Query(SALDOS + " WHERE c.cliente.red.id = :redId")
    List<Object[]> findSaldosDeRed(Integer redId);

    List<Cargo> findByClienteIdOrderByPeriodo(Integer clienteId);

    // [id del cliente, periodo] de todos los cargos: liviano, para ver a quién le faltan
    @Query("SELECT c.cliente.id, c.periodo FROM Cargo c")
    List<Object[]> findClienteYPeriodo();
}
