package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.RegistrarRenovacionStarlinkRequest;
import com.escuderoseyner.wisp.dto.RenovacionStarlinkResponse;
import com.escuderoseyner.wisp.model.Caja;
import com.escuderoseyner.wisp.model.CajaMovimiento;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.model.StarlinkRenovacion;
import com.escuderoseyner.wisp.model.TipoMovimientoCaja;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.repository.CajaMovimientoRepository;
import com.escuderoseyner.wisp.repository.CajaRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.repository.StarlinkRenovacionRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.List;

// Pagos del Starlink de una red. Cada pago se guarda aquí y como gasto en la caja de la red.
// Un mes tiene como mucho un pago: si el descuento automático ya había puesto ese mes, el pago lo reemplaza.
@Service
public class StarlinkRenovacionService {

    static final String DESCRIPCION = "Renovación Starlink";

    private final StarlinkRenovacionRepository renovacionRepository;
    private final RedRepository redRepository;
    private final CajaRepository cajaRepository;
    private final CajaMovimientoRepository movimientoRepository;
    private final UsuarioRepository usuarioRepository;
    private final CajaService cajaService;
    private final AlcanceRedes alcanceRedes;

    public StarlinkRenovacionService(StarlinkRenovacionRepository renovacionRepository, RedRepository redRepository,
                                     CajaRepository cajaRepository, CajaMovimientoRepository movimientoRepository,
                                     UsuarioRepository usuarioRepository, CajaService cajaService,
                                     AlcanceRedes alcanceRedes) {
        this.renovacionRepository = renovacionRepository;
        this.redRepository = redRepository;
        this.cajaRepository = cajaRepository;
        this.movimientoRepository = movimientoRepository;
        this.usuarioRepository = usuarioRepository;
        this.cajaService = cajaService;
        this.alcanceRedes = alcanceRedes;
    }

    @Transactional(readOnly = true)
    public List<RenovacionStarlinkResponse> listar(Integer redId) {
        alcanceRedes.actual().verificar(redId);
        return renovacionRepository.findByRedIdOrderByPeriodoDesc(redId).stream().map(this::aResponse).toList();
    }

    // Si el mes ya tenía pago, lo corrige (el nuevo reemplaza al anterior)
    @Transactional
    public RenovacionStarlinkResponse registrar(Integer redId, RegistrarRenovacionStarlinkRequest request,
                                                String usernameAdmin) {
        alcanceRedes.actual().verificar(redId);
        Red red = redRepository.findById(redId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe una red con el id " + redId + "."));
        Usuario admin = usuarioRepository.findByUsername(usernameAdmin)
                .orElseThrow(CredencialesInvalidasException::new);

        LocalDate periodo = parsearPeriodo(request.periodo()).atDay(1);
        LocalDate fecha = request.fecha() == null ? CajaService.hoy() : request.fecha();
        if (fecha.isAfter(CajaService.hoy())) {
            throw new ReglaNegocioException("La fecha del pago no puede ser futura.");
        }

        Caja caja = cajaRepository.findByRedId(redId).orElseGet(() -> {
            Caja nueva = new Caja();
            nueva.setRed(red);
            nueva.setDescuentoDesde(periodo);
            nueva.setDescuentoDia(red.getStarlinkDiaPago() == null ? 1 : red.getStarlinkDiaPago());
            return cajaRepository.save(nueva);
        });

        StarlinkRenovacion renovacion = renovacionRepository.findByRedIdAndPeriodo(redId, periodo)
                .orElseGet(StarlinkRenovacion::new);
        renovacion.setRed(red);
        renovacion.setPeriodo(periodo);
        renovacion.setFecha(fecha);
        renovacion.setMonto(request.monto());
        renovacion.setRegistradoPor(admin);

        // El gasto ocupa el lugar del descuento automático de ese mes (si ya existía, se corrige)
        CajaMovimiento gasto = movimientoRepository
                .findFirstByCajaIdAndTipoAndPeriodo(caja.getId(), TipoMovimientoCaja.DESCUENTO_MENSUAL, periodo)
                .orElseGet(CajaMovimiento::new);
        gasto.setCaja(caja);
        gasto.setTipo(TipoMovimientoCaja.DESCUENTO_MENSUAL);
        gasto.setPeriodo(periodo);
        gasto.setMonto(request.monto());
        gasto.setFecha(fecha);
        gasto.setDescripcion(DESCRIPCION + " (pagado el " + fecha + ")");
        gasto.setUsuario(admin);
        movimientoRepository.save(gasto);

        return aResponse(renovacionRepository.save(renovacion));
    }

    // Borra el pago y su gasto. Si el descuento automático está activo, vuelve a ponerse ese mes.
    @Transactional
    public void eliminar(Integer redId, Integer renovacionId) {
        alcanceRedes.actual().verificar(redId);
        StarlinkRenovacion renovacion = renovacionRepository.findByIdAndRedId(renovacionId, redId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe ese pago de Starlink en esta red."));
        cajaRepository.findByRedId(redId).ifPresent(caja -> {
            movimientoRepository.findFirstByCajaIdAndTipoAndPeriodo(caja.getId(),
                            TipoMovimientoCaja.DESCUENTO_MENSUAL, renovacion.getPeriodo())
                    .ifPresent(gasto -> {
                        movimientoRepository.delete(gasto);
                        // Antes de crear el descuento automático: el borrado debe ir primero (UNIQUE por mes)
                        movimientoRepository.flush();
                    });
        });
        renovacionRepository.delete(renovacion);
        renovacionRepository.flush();
        cajaRepository.findByRedId(redId).ifPresent(caja -> cajaService.aplicarDescuentosPendientes(caja.getId()));
    }

    // "2026-12" -> YearMonth. Si el formato no sirve, error claro en español.
    static YearMonth parsearPeriodo(String texto) {
        try {
            return YearMonth.parse(texto.trim());
        } catch (DateTimeParseException | NullPointerException e) {
            throw new ReglaNegocioException("El mes \"" + texto + "\" no es válido. Usa el formato AAAA-MM (ej: 2026-12).");
        }
    }

    private RenovacionStarlinkResponse aResponse(StarlinkRenovacion r) {
        BigDecimal monto = r.getMonto();
        return new RenovacionStarlinkResponse(r.getId(), YearMonth.from(r.getPeriodo()).toString(), r.getFecha(),
                monto, r.getRegistradoPor().getNombreMostrar());
    }
}
