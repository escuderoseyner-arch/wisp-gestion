package com.escuderoseyner.wisp.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

// Pago del Starlink de una red (script 016). Se guarda también como gasto en la caja de la red,
// y reemplaza al descuento automático de ese mes.
@Entity
@Table(name = "starlink_renovaciones")
@Getter
@Setter
public class StarlinkRenovacion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "red_id", nullable = false)
    private Red red;

    // Primer día del mes que cubre el pago
    @Column(nullable = false)
    private LocalDate periodo;

    // Día en que se pagó
    @Column(nullable = false)
    private LocalDate fecha;

    @Column(nullable = false, precision = 8, scale = 2)
    private BigDecimal monto;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "registrado_por", nullable = false)
    private Usuario registradoPor;

    // Lo llena MySQL solo (DEFAULT CURRENT_TIMESTAMP), Java no lo toca
    @Column(name = "creado_en", insertable = false, updatable = false)
    private LocalDateTime creadoEn;
}
