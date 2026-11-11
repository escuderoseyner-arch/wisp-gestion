package com.escuderoseyner.wisp.repository;

import com.escuderoseyner.wisp.model.Pago;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

// Cada Pago es un abono (ver PagoAplicacion)
public interface PagoRepository extends JpaRepository<Pago, Integer> {

    // Abonos de un cliente, del más reciente al más antiguo, con el admin que registró cada uno
    @Query("""
            SELECT p FROM Pago p JOIN FETCH p.registradoPor
            WHERE p.cliente.id = :clienteId
            ORDER BY p.fechaPago DESC, p.id DESC
            """)
    List<Pago> findHistorialDeCliente(Integer clienteId);

    // [id del abono, lo que aún no se aplicó], del más antiguo al más nuevo (en ese orden se reparten)
    @Query("""
            SELECT p.id, p.monto - (SELECT COALESCE(SUM(a.monto), 0) FROM PagoAplicacion a WHERE a.pago.id = p.id)
            FROM Pago p
            WHERE p.cliente.id = :clienteId
            ORDER BY p.fechaPago, p.id
            """)
    List<Object[]> findDisponibleDeCliente(Integer clienteId);

    // Abonos recibidos entre dos fechas, con su cliente ("pagos de esta semana", "cobrado del mes")
    @Query("""
            SELECT p FROM Pago p JOIN FETCH p.cliente
            WHERE p.fechaPago BETWEEN :desde AND :hasta
            ORDER BY p.fechaPago DESC, p.id DESC
            """)
    List<Pago> findRecibidosEntre(LocalDate desde, LocalDate hasta);

    // [id del cliente, suma de sus abonos] (saldo a favor = esto - lo aplicado)
    @Query("SELECT p.cliente.id, SUM(p.monto) FROM Pago p GROUP BY p.cliente.id")
    List<Object[]> findTotalAbonadoPorCliente();

    // [id del pago, nombre del admin que lo registró] (para el historial de la caja)
    @Query("SELECT p.id, u.nombreMostrar FROM Pago p JOIN p.registradoPor u WHERE p.id IN :ids")
    List<Object[]> findNombreRegistradorDe(Collection<Integer> ids);
}
