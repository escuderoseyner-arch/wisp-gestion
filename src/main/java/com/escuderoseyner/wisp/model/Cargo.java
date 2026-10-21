package com.escuderoseyner.wisp.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

// Lo que un cliente debe pagar en un mes. Se crea con el precio de su plan en ese momento
// y ese monto ya no cambia: si el plan cambia de precio, los meses pasados quedan igual.
// Solo el ADMIN lo modifica, con un ajuste (CargoAjuste).
@Entity
@Table(name = "cargos")
@Getter
@Setter
public class Cargo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "cliente_id", nullable = false)
    private Cliente cliente;

    // Primer día del mes (ej: 2026-10-01 = octubre)
    @Column(nullable = false)
    private LocalDate periodo;

    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal monto;

    @Column(name = "creado_en", insertable = false, updatable = false)
    private LocalDateTime creadoEn;
}
