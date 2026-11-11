package com.escuderoseyner.wisp.security;

import com.escuderoseyner.wisp.controller.AdministradorController;
import com.escuderoseyner.wisp.controller.AvisoController;
import com.escuderoseyner.wisp.controller.CajaController;
import com.escuderoseyner.wisp.controller.ClienteController;
import com.escuderoseyner.wisp.controller.ColaController;
import com.escuderoseyner.wisp.controller.MikrotikController;
import com.escuderoseyner.wisp.controller.PaginaAvisoController;
import com.escuderoseyner.wisp.controller.PagoController;
import com.escuderoseyner.wisp.controller.PlanController;
import com.escuderoseyner.wisp.controller.PortalClienteController;
import com.escuderoseyner.wisp.controller.RedController;
import com.escuderoseyner.wisp.controller.TerminalController;
import com.escuderoseyner.wisp.model.Rol;
import com.escuderoseyner.wisp.model.Usuario;
import com.escuderoseyner.wisp.service.AccesoDenegadoException;
import com.escuderoseyner.wisp.service.AdministradorService;
import com.escuderoseyner.wisp.service.AvisoService;
import com.escuderoseyner.wisp.service.CajaService;
import com.escuderoseyner.wisp.service.ClienteService;
import com.escuderoseyner.wisp.service.ColaService;
import com.escuderoseyner.wisp.service.MikrotikService;
import com.escuderoseyner.wisp.service.TokenRedInvalidoException;
import com.escuderoseyner.wisp.service.CuentaClienteService;
import com.escuderoseyner.wisp.service.PagoService;
import com.escuderoseyner.wisp.service.ReportePagosService;
import com.escuderoseyner.wisp.service.PlanService;
import com.escuderoseyner.wisp.service.PortalClienteService;
import com.escuderoseyner.wisp.service.RedService;
import com.escuderoseyner.wisp.service.TerminalService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Prueba las reglas de acceso con tokens JWT REALES (firmados con JwtService y validados por
// el JwtDecoder de SecurityConfig). Los servicios son simulados: aquí solo importa quién entra.
@WebMvcTest(controllers = {AdministradorController.class, CajaController.class, ClienteController.class, PagoController.class, PlanController.class,
        PortalClienteController.class, RedController.class, ColaController.class, MikrotikController.class,
        TerminalController.class, AvisoController.class, PaginaAvisoController.class})
@Import({SecurityConfig.class, RespuestasSeguridad.class, JwtService.class})
@TestPropertySource(properties = {
        // Clave SOLO para pruebas (32 bytes en Base64). La real viene de JWT_SECRET.
        "app.jwt.secret=cHJ1ZWJhcy1zb2xvLXBhcmEtdGVzdHMtMzItYnl0ZXM=",
        "app.jwt.expiracion-minutos=60"
})
class SeguridadRutasTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    // Consulta la base de datos en cada petición: aquí se simula
    @MockitoBean
    private UsuarioVigenteValidator usuarioVigenteValidator;

    @MockitoBean
    private UserDetailsService userDetailsService;

    @MockitoBean
    private ClienteService clienteService;

    @MockitoBean
    private CuentaClienteService cuentaClienteService;

    @MockitoBean
    private PagoService pagoService;

    @MockitoBean
    private PlanService planService;

    @MockitoBean
    private ReportePagosService reportePagosService;

    @MockitoBean
    private PortalClienteService portalClienteService;

    @MockitoBean
    private AdministradorService administradorService;

    @MockitoBean
    private RedService redService;

    @MockitoBean
    private ColaService colaService;

    @MockitoBean
    private MikrotikService mikrotikService;

    @MockitoBean
    private TerminalService terminalService;

    @MockitoBean
    private CajaService cajaService;

    @MockitoBean
    private AvisoService avisoService;

    @BeforeEach
    void usuarioVigente() {
        when(usuarioVigenteValidator.validate(any())).thenReturn(OAuth2TokenValidatorResult.success());
    }

    private String token(String username, Rol rol, boolean debeCambiarPassword) {
        Usuario usuario = new Usuario();
        usuario.setUsername(username);
        usuario.setRol(rol);
        usuario.setDebeCambiarPassword(debeCambiarPassword);
        return "Bearer " + jwtService.generarToken(usuario);
    }

    private String tokenCliente() {
        return token("900000001", Rol.CLIENTE, false);
    }

    private String tokenAdmin() {
        return token("admin", Rol.ADMIN, false);
    }

    private String tokenOperador() {
        return token("lucho", Rol.OPERADOR, false);
    }

    @Test
    @DisplayName("Un OPERADOR ve panel de cobros: clientes, su conexión, pagos y caja")
    void operadorPuedeVer() throws Exception {
        String operador = tokenOperador();
        for (String ruta : new String[]{"/api/admin/clientes", "/api/admin/clientes/2", "/api/admin/clientes/2/cola",
                "/api/admin/pagos/mes", "/api/admin/pagos/cliente/2", "/api/admin/cajas", "/api/admin/cajas/1",
                "/api/admin/cajas/1/movimientos"}) {
            mockMvc.perform(get(ruta).header("Authorization", operador)).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("Excel de pagos: el OPERADOR lo descarga de sus redes; de otra red, 403; un CLIENTE nunca")
    void excelDePagos() throws Exception {
        String operador = tokenOperador();
        when(reportePagosService.generar(eq(2026), any(), eq(null)))
                .thenReturn(new ReportePagosService.ArchivoExcel("pagos_shiaunto_2026.xlsx", new byte[]{1, 2}));
        when(reportePagosService.generar(any(), any(), eq(2))).thenThrow(new AccesoDenegadoException());

        mockMvc.perform(get("/api/admin/pagos/excel?anio=2026&mes=2026-10").header("Authorization", operador))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type",
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andExpect(header().string("Content-Disposition",
                        org.hamcrest.Matchers.containsString("pagos_shiaunto_2026.xlsx")));
        mockMvc.perform(get("/api/admin/pagos/excel?anio=2026&redId=2").header("Authorization", operador))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/pagos/excel?anio=2026").header("Authorization", token("C-01", Rol.CLIENTE, false)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/pagos/excel?anio=2026")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Un OPERADOR registra retiros, pero no edita ni borra nada")
    void operadorNoEditaNiBorra() throws Exception {
        String operador = tokenOperador();
        mockMvc.perform(post("/api/admin/cajas/1/retiros").header("Authorization", operador)
                        .contentType("application/json")
                        .content("{\"monto\": 10.00, \"descripcion\": \"Compra de cable\"}"))
                .andExpect(status().isCreated());

        // Simula y registra abonos, pero los ajustes o descuentos de un mes son solo del ADMIN
        mockMvc.perform(post("/api/admin/pagos/simular").header("Authorization", operador)
                        .contentType("application/json").content("{\"clienteId\": 2, \"monto\": 50.00}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/admin/pagos/cargos/9/ajustes").header("Authorization", operador)
                        .contentType("application/json").content("{\"monto\": -10.00, \"motivo\": \"Sin servicio\"}"))
                .andExpect(status().isForbidden());
        verify(pagoService, never()).ajustar(any(), any(), any());
        mockMvc.perform(delete("/api/admin/pagos/5").header("Authorization", operador)).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/admin/cajas/1/retiros/7").header("Authorization", operador)).andExpect(status().isForbidden());
        mockMvc.perform(put("/api/admin/cajas/1/descuento").header("Authorization", operador)
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mockMvc.perform(put("/api/admin/clientes/2").header("Authorization", operador)
                .contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/clientes/2/retirar").header("Authorization", operador)).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/clientes/2/cortar").header("Authorization", operador)).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/admin/redes/1/comandos").header("Authorization", operador)).andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/clientes/2/cuenta/restablecer-password").header("Authorization", operador)
                .contentType("application/json").content("{\"password\": \"Clave-nueva-1\"}")).andExpect(status().isForbidden());
        for (String ruta : new String[]{"/api/admin/planes", "/api/admin/redes", "/api/admin/administradores",
                "/api/admin/redes/1/comandos", "/api/admin/redes/1/panel"}) {
            mockMvc.perform(get(ruta).header("Authorization", operador)).andExpect(status().isForbidden());
        }
        verify(cajaService, never()).eliminarRetiro(any(), any());
        verifyNoInteractions(planService, redService, administradorService, terminalService, cuentaClienteService);
    }

    @Test
    @DisplayName("Un OPERADOR que pide algo de una red que no tiene asignada recibe 403")
    void operadorOtraRed() throws Exception {
        String operador = tokenOperador();
        when(clienteService.detalle(20)).thenThrow(new AccesoDenegadoException());
        when(pagoService.resumenDelMes(any(), eq(2))).thenThrow(new AccesoDenegadoException());
        when(pagoService.registrar(any(), any())).thenThrow(new AccesoDenegadoException());

        mockMvc.perform(get("/api/admin/clientes/20").header("Authorization", operador))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/admin/pagos/mes?redId=2").header("Authorization", operador))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/admin/pagos").header("Authorization", operador)
                        .contentType("application/json")
                        .content("{\"clienteId\": 20, \"monto\": 40.00,"
                                + " \"fechaPago\": \"2026-10-05\", \"metodo\": \"EFECTIVO\"}"))
                .andExpect(status().isForbidden());

        // Ve la lista de SUS redes (para el selector), pero no puede asignarse redes
        mockMvc.perform(get("/api/admin/redes/visibles").header("Authorization", operador)).andExpect(status().isOk());
        mockMvc.perform(put("/api/admin/administradores/3/redes").header("Authorization", operador)
                .contentType("application/json").content("{\"redIds\": [1, 2]}")).andExpect(status().isForbidden());
        verify(administradorService, never()).cambiarRedes(any(), any(), any());
    }

    @Test
    @DisplayName("Sin token: 401")
    void sinToken() throws Exception {
        mockMvc.perform(get("/api/admin/clientes")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/cliente/resumen")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Token con firma inválida: 401")
    void tokenFalsificado() throws Exception {
        String falso = tokenAdmin() + "x";
        mockMvc.perform(get("/api/admin/clientes").header("Authorization", falso))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Un CLIENTE no puede entrar a ninguna ruta de /api/admin/**")
    void clienteNoEntraAAdmin() throws Exception {
        String cliente = tokenCliente();
        for (String ruta : new String[]{"/api/admin/clientes", "/api/admin/clientes/2", "/api/admin/pagos/cliente/2",
                "/api/admin/pagos/mes", "/api/admin/planes", "/api/admin/administradores", "/api/admin/redes",
                "/api/admin/redes/1/colas", "/api/admin/clientes/2/cola",
                "/api/admin/redes/1/comandos", "/api/admin/redes/1/panel"}) {
            mockMvc.perform(get(ruta).header("Authorization", cliente)).andExpect(status().isForbidden());
        }
        verifyNoInteractions(clienteService, pagoService, planService, administradorService, redService, colaService,
                terminalService);
    }

    @Test
    @DisplayName("Un ADMIN sí entra a /api/admin/**, pero no al portal del cliente")
    void adminEntraAAdmin() throws Exception {
        String admin = tokenAdmin();
        mockMvc.perform(get("/api/admin/clientes").header("Authorization", admin)).andExpect(status().isOk());
        mockMvc.perform(get("/api/cliente/resumen").header("Authorization", admin)).andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("El portal usa el cliente del token aunque se mande otro id en la URL")
    void portalIgnoraIdDeOtroCliente() throws Exception {
        mockMvc.perform(get("/api/cliente/resumen").param("clienteId", "2").header("Authorization", tokenCliente()))
                .andExpect(status().isOk());
        verify(portalClienteService).resumen("900000001");
    }

    @Test
    @DisplayName("Con contraseña temporal sin cambiar, solo puede cambiarla: el portal da 403")
    void debeCambiarPassword() throws Exception {
        mockMvc.perform(get("/api/cliente/resumen").header("Authorization", token("900000001", Rol.CLIENTE, true)))
                .andExpect(status().isForbidden());
        verifyNoInteractions(portalClienteService);
    }

    @Test
    @DisplayName("Usuario desactivado o con contraseña cambiada (validador falla): 401")
    void usuarioYaNoVigente() throws Exception {
        when(usuarioVigenteValidator.validate(any())).thenReturn(
                OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "La sesión ya no es válida", null)));
        mockMvc.perform(get("/api/cliente/resumen").header("Authorization", tokenCliente()))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(portalClienteService);
    }

    @Test
    @DisplayName("Aviso por Wi-Fi: la página y el \"Entendido\" son públicos; nada más de /api/public acepta POST")
    void avisoPublico() throws Exception {
        mockMvc.perform(get("/api/public/aviso/TokenDeAvisoDePrueba_123456")).andExpect(status().isOk());
        mockMvc.perform(post("/api/public/aviso/TokenDeAvisoDePrueba_123456/entendido")).andExpect(status().isOk());
        verify(avisoService).entendido("TokenDeAvisoDePrueba_123456");
        mockMvc.perform(post("/api/public/aviso/TokenDeAvisoDePrueba_123456")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/aviso/TokenDeAvisoDePrueba_123456")).andExpect(forwardedUrl("/aviso.html"));
        mockMvc.perform(get("/aviso")).andExpect(forwardedUrl("/aviso.html"));
        // El aviso no da acceso a nada del admin
        mockMvc.perform(get("/api/admin/clientes")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("El MikroTik entra sin login, pero con un token de red inválido recibe 401 vacío")
    void mikrotikTokenInvalido() throws Exception {
        when(mikrotikService.consultar(any(), any())).thenThrow(new TokenRedInvalidoException());
        mockMvc.perform(get("/api/mikrotik/acciones").header("X-Red-Token", "token-que-no-existe-0000"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
    }

    @Test
    @DisplayName("Comando corto de instalación: con token inválido responde 401 vacío (no se importa nada)")
    void instalarTokenInvalido() throws Exception {
        when(mikrotikService.instalador(any(), any(), any())).thenThrow(new TokenRedInvalidoException());
        mockMvc.perform(get("/api/mikrotik/instalar").header("X-Red-Token", "token-que-no-existe-0000"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().string(""));
    }

    @Test
    @DisplayName("Bootstrap del puente: sin login, y con token inválido o nada pendiente responde 200 vacío")
    void bootstrapVacio() throws Exception {
        when(mikrotikService.bootstrap(any(), any(), any())).thenReturn("");
        mockMvc.perform(get("/api/mikrotik/bootstrap").header("X-Red-Token", "token-que-no-existe-0000"))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
    }

    @Test
    @DisplayName("El MikroTik con token válido recibe texto plano")
    void mikrotikTokenValido() throws Exception {
        String respuesta = "# wisp-sync v1\n# fin\n";
        when(mikrotikService.consultar(any(), any())).thenReturn(respuesta);
        mockMvc.perform(get("/api/mikrotik/acciones").header("X-Red-Token", "token-valido-0000000000"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/plain"))
                .andExpect(content().string(respuesta));
    }
}
