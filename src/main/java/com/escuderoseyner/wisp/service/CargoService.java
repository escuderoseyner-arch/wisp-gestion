package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.AjusteRequest;
import com.escuderoseyner.wisp.model.Cargo;
import com.escuderoseyner.wisp.model.CargoAjuste;
import com.escuderoseyner.wisp.model.Cliente;
import com.escuderoseyner.wisp.model.PagoAplicacion;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.repository.CargoAjusteRepository;
import com.escuderoseyner.wisp.repository.CargoRepository;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.PagoAplicacionRepository;
import com.escuderoseyner.wisp.repository.PagoRepository;
import com.escuderoseyner.wisp.repository.UsuarioRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Cargos de cada mes y reparto de los abonos (las reglas están en RepartoAbonos).
// Se cumple siempre: si un cliente tiene saldo a favor, no tiene meses pendientes.
@Service
public class CargoService {

    private final CargoRepository cargoRepository;
    private final CargoAjusteRepository ajusteRepository;
    private final PagoAplicacionRepository aplicacionRepository;
    private final PagoRepository pagoRepository;
    private final ClienteRepository clienteRepository;
    private final UsuarioRepository usuarioRepository;
    private final AlcanceRedes alcanceRedes;

    public CargoService(CargoRepository cargoRepository, CargoAjusteRepository ajusteRepository,
                        PagoAplicacionRepository aplicacionRepository, PagoRepository pagoRepository,
                        ClienteRepository clienteRepository, UsuarioRepository usuarioRepository,
                        AlcanceRedes alcanceRedes) {
        this.cargoRepository = cargoRepository;
        this.ajusteRepository = ajusteRepository;
        this.aplicacionRepository = aplicacionRepository;
        this.pagoRepository = pagoRepository;
        this.clienteRepository = clienteRepository;
        this.usuarioRepository = usuarioRepository;
        this.alcanceRedes = alcanceRedes;
    }

    // Meses que deben tener cargo: desde el mes de su inicio hasta este mes (o el de su retiro)
    public static List<YearMonth> mesesConCargo(Cliente cliente, YearMonth actual) {
        List<YearMonth> meses = new ArrayList<>();
        YearMonth ultimo = cliente.getFechaRetiro() != null && YearMonth.from(cliente.getFechaRetiro()).isBefore(actual)
                ? YearMonth.from(cliente.getFechaRetiro())
                : actual;
        for (YearMonth m = YearMonth.from(cliente.getFechaInicio()); !m.isAfter(ultimo); m = m.plusMonths(1)) {
            meses.add(m);
        }
        return meses;
    }

    // ---------- Generar los cargos ----------

    // Clientes a los que les falta algún cargo (lo usa la tarea que corre cada hora)
    @Transactional(readOnly = true)
    public List<Integer> clientesPorPonerAlDia() {
        YearMonth actual = YearMonth.now();
        Map<Integer, Set<YearMonth>> tiene = new HashMap<>();
        for (Object[] fila : cargoRepository.findClienteYPeriodo()) {
            tiene.computeIfAbsent((Integer) fila[0], id -> new HashSet<>()).add(YearMonth.from((LocalDate) fila[1]));
        }
        return clienteRepository.findAll().stream()
                .filter(c -> !tiene.getOrDefault(c.getId(), Set.of()).containsAll(mesesConCargo(c, actual)))
                .map(Cliente::getId)
                .toList();
    }

    @Transactional
    public void sincronizar(Integer clienteId) {
        sincronizar(clienteRepository.findById(clienteId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe un cliente con el id " + clienteId + ".")));
    }

    // Crea los cargos que falten con el precio ACTUAL de su plan y borra los que quedaron fuera
    // de su periodo (ej: le cambiaron la fecha de inicio) si no tienen abonos ni ajustes.
    // Después aplica su saldo a favor. Se llama al crear o editar un cliente y antes de cada abono.
    @Transactional
    public void sincronizar(Cliente cliente) {
        Set<YearMonth> deben = new HashSet<>(mesesConCargo(cliente, YearMonth.now()));
        Set<YearMonth> existen = new HashSet<>();
        for (Cargo cargo : cargoRepository.findByClienteIdOrderByPeriodo(cliente.getId())) {
            YearMonth mes = YearMonth.from(cargo.getPeriodo());
            existen.add(mes);
            if (!deben.contains(mes) && !aplicacionRepository.existsByCargoId(cargo.getId())
                    && !ajusteRepository.existsByCargoId(cargo.getId())) {
                cargoRepository.delete(cargo);
            }
        }
        for (YearMonth mes : deben) {
            if (!existen.contains(mes)) {
                Cargo cargo = new Cargo();
                cargo.setCliente(cliente);
                cargo.setPeriodo(mes.atDay(1));
                cargo.setMonto(cliente.getPlan().getPrecio());
                cargoRepository.save(cargo);
            }
        }
        cargoRepository.flush();
        aplicarSaldo(cliente.getId());
    }

    // ---------- Repartir ----------

    // Lo que los abonos de un cliente todavía no aplicaron, del más antiguo al más nuevo
    @Transactional(readOnly = true)
    public List<RepartoAbonos.Abono> abonosDisponibles(Integer clienteId) {
        return pagoRepository.findDisponibleDeCliente(clienteId).stream()
                .map(f -> new RepartoAbonos.Abono((Integer) f[0], decimal(f[1])))
                .filter(a -> a.disponible().signum() > 0)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SaldoCargo> saldos(Integer clienteId) {
        return cargoRepository.findSaldosDeCliente(clienteId).stream().map(SaldoCargo::de).toList();
    }

    // Aplica el saldo a favor a los meses pendientes, del más antiguo al más nuevo
    @Transactional
    public List<RepartoAbonos.Aplicacion> aplicarSaldo(Integer clienteId) {
        List<RepartoAbonos.Abono> abonos = abonosDisponibles(clienteId);
        if (abonos.isEmpty()) {
            return List.of();
        }
        List<RepartoAbonos.Aplicacion> aplicaciones = RepartoAbonos.repartir(abonos, saldos(clienteId));
        for (RepartoAbonos.Aplicacion a : aplicaciones) {
            // Si ese abono ya tenía una parte en ese mes (ej: después de un ajuste), se suma
            PagoAplicacion fila = aplicacionRepository.findByPagoIdAndCargoId(a.pagoId(), a.cargoId())
                    .orElseGet(() -> {
                        PagoAplicacion nueva = new PagoAplicacion();
                        nueva.setPago(pagoRepository.getReferenceById(a.pagoId()));
                        nueva.setCargo(cargoRepository.getReferenceById(a.cargoId()));
                        nueva.setMonto(BigDecimal.ZERO);
                        return nueva;
                    });
            fila.setMonto(fila.getMonto().add(a.monto()));
            aplicacionRepository.save(fila);
        }
        aplicacionRepository.flush();
        return aplicaciones;
    }

    // ---------- Ajustes (solo ADMIN, ver SecurityConfig) ----------

    @Transactional
    public Integer ajustar(Integer cargoId, AjusteRequest request, String usernameAdmin) {
        Cargo cargo = cargoRepository.findById(cargoId)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe ese mes en la cuenta del cliente."));
        Cliente cliente = cargo.getCliente();
        alcanceRedes.actual().verificar(cliente);
        Usuario admin = usuarioRepository.findByUsername(usernameAdmin)
                .orElseThrow(CredencialesInvalidasException::new);
        if (request.monto().signum() == 0) {
            throw new ReglaNegocioException("El ajuste no puede ser 0.");
        }

        SaldoCargo antes = saldos(cliente.getId()).stream()
                .filter(s -> s.cargoId().equals(cargoId))
                .findFirst()
                .orElseThrow();
        BigDecimal actual = antes.monto().add(antes.ajustes());
        if (actual.add(request.monto()).signum() < 0) {
            throw new ReglaNegocioException("El descuento no puede ser mayor que lo que debe ese mes ("
                    + actual.toPlainString() + ").");
        }

        CargoAjuste ajuste = new CargoAjuste();
        ajuste.setCargo(cargo);
        ajuste.setMonto(request.monto());
        ajuste.setMotivo(request.motivo().trim());
        ajuste.setUsuario(admin);
        ajusteRepository.saveAndFlush(ajuste);

        // Si el mes quedó pagado de más, lo abonado de más vuelve a ser saldo a favor (y se reparte)
        SaldoCargo despues = new SaldoCargo(antes.cargoId(), antes.clienteId(), antes.periodo(), antes.monto(),
                antes.ajustes().add(request.monto()), antes.abonado());
        if (despues.excedente().signum() > 0) {
            List<PagoAplicacion> delCargo = aplicacionRepository.findDeCargoMasNuevaPrimero(cargoId);
            List<RepartoAbonos.Existente> existentes = delCargo.stream()
                    .map(a -> new RepartoAbonos.Existente(a.getId(), a.getPago().getId(), a.getMonto()))
                    .toList();
            Map<Integer, PagoAplicacion> porId = new HashMap<>();
            delCargo.forEach(a -> porId.put(a.getId(), a));
            for (RepartoAbonos.Devolucion d : RepartoAbonos.devolver(existentes, despues.excedente())) {
                PagoAplicacion fila = porId.get(d.aplicacionId());
                if (d.nuevoMonto().signum() == 0) {
                    aplicacionRepository.delete(fila);
                } else {
                    fila.setMonto(d.nuevoMonto());
                }
            }
            aplicacionRepository.flush();
        }
        aplicarSaldo(cliente.getId());
        return cliente.getId();
    }

    private static BigDecimal decimal(Object valor) {
        return valor instanceof BigDecimal b ? b : new BigDecimal(valor.toString());
    }
}
