package com.escuderoseyner.wisp.service;

import com.escuderoseyner.wisp.dto.ConfiguracionPublicaResponse;
import com.escuderoseyner.wisp.dto.ConfiguracionRequest;
import com.escuderoseyner.wisp.dto.ConfiguracionResponse;
import com.escuderoseyner.wisp.model.Configuracion;
import com.escuderoseyner.wisp.repository.ConfiguracionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ConfiguracionService {

    // La tabla configuracion tiene una sola fila, siempre con id = 1
    private static final Integer ID_CONFIGURACION = 1;

    // Variables que se pueden usar en la plantilla de recordatorio
    public static final Set<String> VARIABLES_PLANTILLA = Set.of("nombre", "monto", "mes");
    private static final Pattern VARIABLE = Pattern.compile("\\{([^{}]*)}");

    private static final Pattern RUC = Pattern.compile("^\\d{11}$");
    private static final Pattern TELEFONO = Pattern.compile("^\\d{6,15}$");
    private static final Pattern CODIGO_PAIS = Pattern.compile("^[1-9]\\d{0,3}$");
    private static final Pattern URL_LOGO = Pattern.compile("^(https://|/)\\S+$");

    private final ConfiguracionRepository configuracionRepository;

    public ConfiguracionService(ConfiguracionRepository configuracionRepository) {
        this.configuracionRepository = configuracionRepository;
    }

    // Si todavía no hay configuración, se usa un nombre genérico para que el login siga funcionando
    @Transactional(readOnly = true)
    public ConfiguracionPublicaResponse obtenerPublica() {
        return configuracionRepository.findById(ID_CONFIGURACION)
                .map(c -> new ConfiguracionPublicaResponse(c.getNombreEmpresa(), c.getLogoUrl(),
                        c.getWhatsappSoporte(), c.getCodigoPais()))
                .orElse(new ConfiguracionPublicaResponse("Gestión WISP", null, null, null));
    }

    // Días de gracia después del día de pago antes de considerar un mes VENCIDO
    @Transactional(readOnly = true)
    public int diasTolerancia() {
        return configuracionRepository.findById(ID_CONFIGURACION)
                .map(Configuracion::getDiasTolerancia)
                .orElse(3);
    }

    @Transactional(readOnly = true)
    public String moneda() {
        return configuracionRepository.findById(ID_CONFIGURACION)
                .map(Configuracion::getMoneda)
                .orElse("S/");
    }

    // Velocidades de castigo por morosidad y horas de gracia (script 014)
    @Transactional(readOnly = true)
    public Castigo castigo() {
        Configuracion c = buscarOCrear();
        return new Castigo(c.getCastigoNivel1BajadaMbps(), c.getCastigoNivel1SubidaMbps(),
                c.getCastigoNivel2BajadaMbps(), c.getCastigoNivel2SubidaMbps(), c.getCastigoGraciaHoras());
    }

    // Mbps de bajada y subida de cada nivel, y horas que pasan desde el aviso hasta el castigo
    public record Castigo(int bajadaNivel1, int subidaNivel1, int bajadaNivel2, int subidaNivel2, int horasGracia) {
    }

    // ---------- Edición por el ADMIN ----------

    @Transactional(readOnly = true)
    public ConfiguracionResponse obtener() {
        return aResponse(buscarOCrear());
    }

    @Transactional
    public ConfiguracionResponse actualizar(ConfiguracionRequest request) {
        String ruc = limpiar(request.ruc());
        String logoUrl = limpiar(request.logoUrl());
        String whatsapp = soloDigitos(request.whatsappSoporte());
        String codigoPais = soloDigitos(request.codigoPais());
        String yapeNumero = soloDigitos(request.yapeNumero());
        String plantilla = request.plantillaRecordatorio().trim();
        String avisoSuave = request.avisoTextoSuave().trim();
        String avisoVencido = request.avisoTextoVencido().trim();
        String avisoSuspendido = request.avisoTextoSuspendido().trim();

        List<String> problemas = new ArrayList<>();
        if (ruc != null && !RUC.matcher(ruc).matches()) {
            problemas.add("El RUC debe tener 11 dígitos.");
        }
        if (logoUrl != null && !URL_LOGO.matcher(logoUrl).matches()) {
            problemas.add("La URL del logo debe empezar con https:// (o con / si es un archivo del sistema).");
        }
        if (whatsapp == null || !TELEFONO.matcher(whatsapp).matches()) {
            problemas.add("El WhatsApp de soporte debe tener entre 6 y 15 dígitos, sin el código de país.");
        }
        if (codigoPais == null || !CODIGO_PAIS.matcher(codigoPais).matches()) {
            problemas.add("El código de país debe tener de 1 a 4 dígitos, sin el + (ej: 51 para Perú).");
        }
        if (yapeNumero != null && !TELEFONO.matcher(yapeNumero).matches()) {
            problemas.add("El número de Yape debe tener entre 6 y 15 dígitos.");
        }
        revisarVariables("La plantilla", plantilla, problemas);
        revisarVariables("El texto del aviso suave", avisoSuave, problemas);
        revisarVariables("El texto del aviso de pago vencido", avisoVencido, problemas);
        revisarVariables("El texto de servicio suspendido", avisoSuspendido, problemas);
        String avisoNivel2 = request.avisoTextoNivel2().trim();
        revisarVariables("El texto del nivel 2", avisoNivel2, problemas);
        if (request.castigoNivel2BajadaMbps() > request.castigoNivel1BajadaMbps()
                || request.castigoNivel2SubidaMbps() > request.castigoNivel1SubidaMbps()) {
            problemas.add("El castigo del nivel 2 no puede ser más rápido que el del nivel 1.");
        }
        if (!problemas.isEmpty()) {
            throw new ReglaNegocioException("Revisa la configuración.", problemas);
        }

        Configuracion c = buscarOCrear();
        c.setNombreEmpresa(request.nombreEmpresa().trim());
        c.setRuc(ruc);
        c.setLogoUrl(logoUrl);
        c.setWhatsappSoporte(whatsapp);
        c.setCodigoPais(codigoPais);
        c.setYapeNumero(yapeNumero);
        c.setYapeTitular(limpiar(request.yapeTitular()));
        c.setCuentaBancaria(limpiar(request.cuentaBancaria()));
        c.setDiasTolerancia(request.diasTolerancia());
        c.setPlantillaRecordatorio(plantilla);
        c.setAvisoTextoSuave(avisoSuave);
        c.setAvisoTextoVencido(avisoVencido);
        c.setAvisoTextoSuspendido(avisoSuspendido);
        c.setAvisoTextoNivel2(avisoNivel2);
        c.setCastigoNivel1BajadaMbps(request.castigoNivel1BajadaMbps());
        c.setCastigoNivel1SubidaMbps(request.castigoNivel1SubidaMbps());
        c.setCastigoNivel2BajadaMbps(request.castigoNivel2BajadaMbps());
        c.setCastigoNivel2SubidaMbps(request.castigoNivel2SubidaMbps());
        c.setCastigoGraciaHoras(request.castigoGraciaHoras());
        return aResponse(configuracionRepository.save(c));
    }

    private static void revisarVariables(String nombre, String texto, List<String> problemas) {
        Matcher variables = VARIABLE.matcher(texto);
        while (variables.find()) {
            if (!VARIABLES_PLANTILLA.contains(variables.group(1))) {
                problemas.add(nombre + " usa la variable {" + variables.group(1)
                        + "}, que no existe. Usa solo {nombre}, {monto} y {mes}.");
            }
        }
    }

    // La fila la crea wisp_db.sql; por si alguien la borró, se crea de nuevo con id = 1
    private Configuracion buscarOCrear() {
        return configuracionRepository.findById(ID_CONFIGURACION).orElseGet(Configuracion::new);
    }

    private static String limpiar(String texto) {
        return texto == null || texto.isBlank() ? null : texto.trim();
    }

    // "+51 987 654-321" -> "51987654321"; vacío -> null
    private static String soloDigitos(String texto) {
        if (texto == null) {
            return null;
        }
        String digitos = texto.replaceAll("\\D", "");
        return digitos.isEmpty() ? null : digitos;
    }

    private ConfiguracionResponse aResponse(Configuracion c) {
        return new ConfiguracionResponse(c.getNombreEmpresa(), c.getRuc(), c.getLogoUrl(), c.getWhatsappSoporte(),
                c.getCodigoPais(), c.getYapeNumero(), c.getYapeTitular(), c.getCuentaBancaria(),
                c.getDiasTolerancia(), c.getPlantillaRecordatorio(), c.getMoneda(),
                c.getAvisoTextoSuave(), c.getAvisoTextoVencido(), c.getAvisoTextoSuspendido(),
                c.getAvisoTextoNivel2(), c.getCastigoNivel1BajadaMbps(), c.getCastigoNivel1SubidaMbps(),
                c.getCastigoNivel2BajadaMbps(), c.getCastigoNivel2SubidaMbps(), c.getCastigoGraciaHoras());
    }
}
