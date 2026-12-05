package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.CrearRedRequest;
import com.escuderoseyner.wisp.dto.DatosRed;
import com.escuderoseyner.wisp.dto.RedRequest;
import com.escuderoseyner.wisp.dto.RedResponse;
import com.escuderoseyner.wisp.dto.PuenteRedResponse;
import com.escuderoseyner.wisp.dto.RedVisibleResponse;
import com.escuderoseyner.wisp.dto.ScriptRedResponse;
import com.escuderoseyner.wisp.dto.TokenRedResponse;
import com.escuderoseyner.wisp.model.EstadoCliente;
import com.escuderoseyner.wisp.model.MotivoAccion;
import com.escuderoseyner.wisp.model.Red;
import com.escuderoseyner.wisp.repository.ClienteRepository;
import com.escuderoseyner.wisp.repository.RedRepository;
import com.escuderoseyner.wisp.security.AlcanceRedes;
import com.escuderoseyner.wisp.security.TokenRed;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

// Las redes (MikroTik) no se borran. El token solo se muestra una vez: al crearla o al cambiarlo.
@Service
public class RedService {

    // Nombres de colas que ya existen en el router (cola padre y protegidas): letras, números,
    // espacio, punto, guion y guion bajo. Nada que rompa una línea de texto para RouterOS.
    private static final Pattern FORMATO_COLA_ROUTER = Pattern.compile("^[A-Za-z0-9._ -]{1,40}$");

    private final RedRepository redRepository;
    private final ClienteRepository clienteRepository;
    private final TokenRed tokenRed;
    private final SincronizacionService sincronizacionService;
    private final ScriptRouterOsService scriptRouterOsService;
    private final AlcanceRedes alcanceRedes;
    private final CajaService cajaService;

    public RedService(RedRepository redRepository, ClienteRepository clienteRepository, TokenRed tokenRed,
                      SincronizacionService sincronizacionService, ScriptRouterOsService scriptRouterOsService,
                      AlcanceRedes alcanceRedes, CajaService cajaService) {
        this.redRepository = redRepository;
        this.clienteRepository = clienteRepository;
        this.tokenRed = tokenRed;
        this.sincronizacionService = sincronizacionService;
        this.scriptRouterOsService = scriptRouterOsService;
        this.alcanceRedes = alcanceRedes;
        this.cajaService = cajaService;
    }

    // Redes que puede ver el usuario actual (para el selector "Todas las redes / ..."): el ADMIN todas,
    // el OPERADOR solo las suyas. Solo id, nombre y prefijo: nada del MikroTik.
    @Transactional(readOnly = true)
    public List<RedVisibleResponse> visibles() {
        Alcance alcance = alcanceRedes.actual();
        List<Red> redes = alcance.todas() ? redRepository.findAllByOrderByNombreAsc()
                : alcance.redIds().isEmpty() ? List.of()
                : redRepository.findByIdInOrderByNombreAsc(alcance.redIds());
        return redes.stream().map(r -> new RedVisibleResponse(r.getId(), r.getNombre(), r.getPrefijoCodigo())).toList();
    }

    @Transactional(readOnly = true)
    public List<RedResponse> listar() {
        return redRepository.findAllByOrderByNombreAsc().stream().map(this::aResponse).toList();
    }

    @Transactional(readOnly = true)
    public RedResponse detalle(Integer id) {
        return aResponse(buscar(id));
    }

    // Sin token propio, la web genera uno y lo devuelve UNA vez.
    // Con token propio (ej: la clave que ya está en el script "puente"), no se devuelve.
    @Transactional
    public TokenRedResponse crear(CrearRedRequest request) {
        List<String> problemas = new ArrayList<>();
        String tokenPropio = limpiar(request.token());
        if (tokenPropio != null) {
            validarToken(tokenPropio, problemas);
        }
        Red red = new Red();
        validarYAplicar(red, request, null, problemas);

        String token = tokenPropio != null ? tokenPropio : tokenRed.generar();
        red.setTokenHash(TokenRed.hash(token));
        red.setInstalacionPendiente(true);
        RedResponse guardada = aResponse(redRepository.save(red));
        return new TokenRedResponse(guardada, tokenPropio != null ? null : token);
    }

    @Transactional
    public RedResponse editar(Integer id, RedRequest request) {
        Red red = buscar(id);
        BigDecimal starlink = request.starlinkMonto() == null ? BigDecimal.ZERO : request.starlinkMonto();
        List<String> problemas = new ArrayList<>(
                problemasStarlink(starlink, request.starlinkDiaPago(), request.starlinkProximoPago()));
        validarYAplicar(red, request, id, problemas);
        red.setStarlinkMonto(starlink);
        red.setStarlinkDiaPago(request.starlinkDiaPago());
        red.setStarlinkProximoPago(request.starlinkProximoPago());
        red.setCajaCombinada(Boolean.TRUE.equals(request.cajaCombinada()));
        // La caja de la red descuenta lo que diga la red, y aparece en el selector de Caja
        cajaService.sincronizarStarlink(red);
        // Si cambió la cola padre, cambia el parent de todas sus colas
        sincronizacionService.recalcularRed(red, MotivoAccion.CAMBIO, null);
        return aResponse(red);
    }

    // OJO: el token anterior deja de valer al instante, también para el script "puente" del router.
    @Transactional
    public TokenRedResponse cambiarToken(Integer id, String tokenRecibido) {
        Red red = buscar(id);
        String tokenPropio = limpiar(tokenRecibido);
        if (tokenPropio != null) {
            List<String> problemas = new ArrayList<>();
            validarToken(tokenPropio, problemas);
            if (!problemas.isEmpty()) {
                throw new ReglaNegocioException("Revisa el token.", problemas);
            }
        }
        String token = tokenPropio != null ? tokenPropio : tokenRed.generar();
        red.setTokenHash(TokenRed.hash(token));
        return new TokenRedResponse(aResponse(red), tokenPropio != null ? null : token);
    }

    // Script para pegar en el MikroTik. Solo si el token escrito corresponde a esta red
    // (así nunca se instala un script con un token equivocado).
    @Transactional(readOnly = true)
    public ScriptRedResponse generarScript(Integer id, String tokenRecibido, String urlDePeticion) {
        Red red = buscar(id);
        String token = tokenRecibido == null ? "" : tokenRecibido.trim();
        if (!TokenRed.formatoValido(token) || !TokenRed.hash(token).equals(red.getTokenHash())) {
            throw new ReglaNegocioException("Ese token no corresponde a la red \"" + red.getNombre() + "\".");
        }
        String url = scriptRouterOsService.urlBase(urlDePeticion);
        return new ScriptRedResponse(scriptRouterOsService.generar(red, token, urlDePeticion),
                scriptRouterOsService.comandoInstalacion(token, urlDePeticion), url,
                url.startsWith("https://"));
    }

    // Script "puente" para pegar en el MikroTik, con la misma verificación del token que generarScript
    @Transactional(readOnly = true)
    public PuenteRedResponse generarPuente(Integer id, String tokenRecibido, String urlDePeticion) {
        Red red = buscar(id);
        String token = tokenRecibido == null ? "" : tokenRecibido.trim();
        if (!TokenRed.formatoValido(token) || !TokenRed.hash(token).equals(red.getTokenHash())) {
            throw new ReglaNegocioException("Ese token no corresponde a la red \"" + red.getNombre() + "\".");
        }
        String url = scriptRouterOsService.urlBase(urlDePeticion);
        return new PuenteRedResponse(scriptRouterOsService.generarPuente(red, token, urlDePeticion), url,
                url.startsWith("https://"));
    }

    // El script "puente" volverá a descargar la instalación (ej: después de actualizar la web)
    @Transactional
    public RedResponse marcarReinstalacion(Integer id) {
        Red red = buscar(id);
        red.setInstalacionPendiente(true);
        return aResponse(red);
    }

    // Aviso de pago por Wi-Fi: el MikroTik pone o quita a sus clientes de wisp-aviso (y las reglas del proxy)
    // en su próxima consulta. Solo hace algo en modo Control.
    @Transactional
    public RedResponse cambiarAviso(Integer id, boolean activo) {
        Red red = buscar(id);
        red.setAvisoActivo(activo);
        sincronizacionService.recalcularRed(red, MotivoAccion.CAMBIO, null);
        return aResponse(red);
    }

    // Para ClienteService
    @Transactional(readOnly = true)
    public Red obtener(Integer id) {
        return buscar(id);
    }

    // true si el sistema NUNCA debe tocar esa cola (la cola padre o una protegida)
    public static boolean esColaProtegida(Red red, String nombreCola) {
        if (nombreCola == null) {
            return false;
        }
        String nombre = nombreCola.trim();
        return red.getColaPadre().equalsIgnoreCase(nombre)
                || separarProtegidas(red.getColasProtegidas()).stream().anyMatch(nombre::equalsIgnoreCase);
    }

    public static List<String> separarProtegidas(String colasProtegidas) {
        if (colasProtegidas == null || colasProtegidas.isBlank()) {
            return List.of();
        }
        return Arrays.stream(colasProtegidas.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    // ---------- Validación ----------

    private void validarYAplicar(Red red, DatosRed datos, Integer idExcluir, List<String> problemas) {
        String nombre = limpiar(datos.nombre());
        if (nombre != null && (idExcluir == null
                ? redRepository.existsByNombreIgnoreCase(nombre)
                : redRepository.existsByNombreIgnoreCaseAndIdNot(nombre, idExcluir))) {
            problemas.add("Ya existe una red con el nombre \"" + nombre + "\".");
        }

        String prefijo = datos.prefijoCodigo() == null ? null : datos.prefijoCodigo().trim().toUpperCase(Locale.ROOT);
        if (prefijo != null && (idExcluir == null
                ? redRepository.existsByPrefijoCodigo(prefijo)
                : redRepository.existsByPrefijoCodigoAndIdNot(prefijo, idExcluir))) {
            problemas.add("Otra red ya usa el prefijo " + prefijo + " para sus códigos.");
        }

        String colaPadre = limpiar(datos.colaPadre());
        if (colaPadre != null && !FORMATO_COLA_ROUTER.matcher(colaPadre).matches()) {
            problemas.add("La cola padre solo puede tener letras, números, espacios, punto, guion y guion bajo.");
        }

        // Sin repetidos (sin importar mayúsculas) y en el orden en que se escribieron
        Set<String> protegidas = new LinkedHashSet<>();
        for (String cola : separarProtegidas(datos.colasProtegidas())) {
            String limpia = limpiar(cola);
            if (!FORMATO_COLA_ROUTER.matcher(limpia).matches()) {
                problemas.add("La cola protegida \"" + limpia + "\" tiene caracteres no permitidos.");
            } else if (protegidas.stream().noneMatch(limpia::equalsIgnoreCase)) {
                protegidas.add(limpia);
            }
        }

        // La cola de un cliente no puede pasar a ser padre ni protegida
        if (idExcluir != null) {
            List<String> colasClientes = clienteRepository.findNombresColaVigentes(idExcluir);
            List<String> intocables = new ArrayList<>(protegidas);
            if (colaPadre != null) {
                intocables.add(colaPadre);
            }
            for (String cola : intocables) {
                if (colasClientes.stream().anyMatch(cola::equalsIgnoreCase)) {
                    problemas.add("La cola \"" + cola + "\" es la cola de un cliente de esta red: no puede ser padre ni protegida.");
                }
            }
        }

        if (!problemas.isEmpty()) {
            throw new ReglaNegocioException("Revisa los datos de la red.", problemas);
        }

        red.setNombre(nombre);
        red.setPrefijoCodigo(prefijo);
        red.setColaPadre(colaPadre);
        red.setColasProtegidas(protegidas.isEmpty() ? null : String.join(",", protegidas));
        red.setIntervaloSegundos(datos.intervaloSegundos());
        red.setModo(datos.modo());
    }

    private void validarToken(String token, List<String> problemas) {
        if (!TokenRed.formatoValido(token)) {
            problemas.add("El token debe tener entre 20 y 128 caracteres: solo letras, números y . _ ~ + / = -");
        } else if (redRepository.existsByTokenHash(TokenRed.hash(token))) {
            problemas.add("Ese token ya lo usa otra red.");
        }
    }

    // ---------- Utilidades ----------

    private Red buscar(Integer id) {
        return redRepository.findById(id)
                .orElseThrow(() -> new RecursoNoEncontradoException("No existe una red con el id " + id + "."));
    }

    // El token NO pasa por aquí con espacios internos: si los tiene, el formato lo rechaza
    private static String limpiar(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        return texto.trim().replaceAll("\\s+", " ");
    }

    private RedResponse aResponse(Red red) {
        return new RedResponse(red.getId(), red.getNombre(), red.getPrefijoCodigo(), red.getColaPadre(),
                separarProtegidas(red.getColasProtegidas()), red.getIntervaloSegundos(), red.getModo(),
                red.getInstalacionPendiente(), red.getAvisoActivo(), red.getUltimaConexion(), red.getUltimoReporte(), red.getUltimaIp(),
                clienteRepository.countByRedIdAndEstadoNot(red.getId(), EstadoCliente.RETIRADO),
                red.getStarlinkMonto(), red.getStarlinkDiaPago(), red.getStarlinkProximoPago(),
                Boolean.TRUE.equals(red.getCajaCombinada()));
    }

    // Starlink (script 015): si la red paga Starlink, hacen falta el día de pago y la fecha del próximo pago
    public static List<String> problemasStarlink(BigDecimal monto, Integer diaPago, LocalDate proximoPago) {
        List<String> problemas = new ArrayList<>();
        if (monto == null || monto.signum() == 0) {
            return problemas;
        }
        if (monto.signum() < 0) {
            problemas.add("El pago de Starlink no puede ser negativo.");
        }
        if (diaPago == null || diaPago < 1 || diaPago > 28) {
            problemas.add("El día de pago del Starlink debe estar entre 1 y 28.");
        }
        if (proximoPago == null) {
            problemas.add("Indica la fecha del próximo pago del Starlink.");
        }
        return problemas;
    }
}
