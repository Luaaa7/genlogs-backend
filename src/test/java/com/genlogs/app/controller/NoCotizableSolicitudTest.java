package com.genlogs.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.genlogs.app.service.MailService;
import com.genlogs.app.support.ClientesDePrueba;

import jakarta.persistence.EntityManager;

/**
 * Marcar una solicitud como no cotizable: RECHAZADA, mensaje al cliente y motivo interno
 * que el portal no muestra.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Import(ClientesDePrueba.class)
class NoCotizableSolicitudTest {

    private static final String MENSAJE = "No encontramos este repuesto para cotizarlo.";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;
    @Autowired private ClientesDePrueba datos;
    @MockitoBean private MailService mail;

    private String jefe;
    private String cliente;
    private String asistente;

    @BeforeEach
    void preparar() {
        jefe = datos.nuevoInterno("JEFE_ADMINISTRATIVO");
        cliente = datos.nuevoCliente();
        asistente = datos.nuevoInterno("ASISTENTE_LOGISTICO");
    }

    @Test
    void marcar_pasaARechazadaAvisaYElPortalNoMuestraElMotivo() throws Exception {
        long id = crearPedido();
        dejarEnEspera(id, datos.idUsuario(asistente));

        mockMvc.perform(post("/api/solicitudes/" + id + "/no-cotizable")
                        .with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("PRODUCTO_NO_ENCONTRADO", "  " + MENSAJE + "  ")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("RECHAZADA"))
                .andExpect(jsonPath("$.motivoNoCotizable").value("PRODUCTO_NO_ENCONTRADO"))
                .andExpect(jsonPath("$.mensajeCliente").value(MENSAJE));

        Map<String, Object> fila = fila(id);
        assertThat(fila.get("MOTIVO_NO_COTIZABLE")).isEqualTo("PRODUCTO_NO_ENCONTRADO");
        assertThat(fila.get("MENSAJE_CLIENTE")).isEqualTo(MENSAJE);
        assertThat(fila.get("PAUSADA_DESDE")).isNull();
        assertThat(fila.get("MOTIVO_PAUSA")).isNull();
        assertThat(fila.get("FECHA_ESTIMADA_TERCERO")).isNull();
        assertThat(eventos(id)).contains("NO_COTIZABLE");

        mockMvc.perform(get("/api/solicitudes/" + id).with(user(jefe).roles("JEFE_ADMINISTRATIVO")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.motivoNoCotizable").value("PRODUCTO_NO_ENCONTRADO"))
                .andExpect(jsonPath("$.mensajeCliente").value(MENSAJE));

        em.clear();
        String detalle = mockMvc.perform(get("/api/portal/pedidos/" + id).with(user(cliente).roles("CLIENTE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("RECHAZADA"))
                .andExpect(jsonPath("$.etapa").value("RECHAZADA"))
                .andExpect(jsonPath("$.mensajeNoCotizable").value(MENSAJE))
                .andReturn().getResponse().getContentAsString();
        String listado = mockMvc.perform(get("/api/portal/pedidos").with(user(cliente).roles("CLIENTE")))
                .andExpect(jsonPath("$[0].mensajeNoCotizable").value(MENSAJE))
                .andReturn().getResponse().getContentAsString();
        for (String json : List.of(detalle, listado)) {
            assertThat(json).doesNotContain("PRODUCTO_NO_ENCONTRADO");
            assertThat(json).doesNotContain("motivoNoCotizable");
            assertThat(json).doesNotContain("NO_COTIZABLE");
            assertThat(json).doesNotContain("motivoPausa");
        }

        Map<String, Object> usuario = jdbc.queryForMap(
                "SELECT correo, nombres FROM usuario WHERE nombre_usuario = ?", cliente);
        verify(mail).enviarCorreo(eq((String) usuario.get("CORREO")), eq((String) usuario.get("NOMBRES")),
                contains("no se pudo cotizar"), anyString(), eq(MENSAJE));
    }

    @Test
    void mensajeVacioOCorto_responde400() throws Exception {
        long id = crearPedido();
        for (String mensaje : new String[] {"", "   ", "muy corto", "x".repeat(501)}) {
            mockMvc.perform(post("/api/solicitudes/" + id + "/no-cotizable")
                            .with(user(jefe).roles("JEFE_ADMINISTRATIVO"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(cuerpo("OTRO", mensaje)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").exists());
        }
        assertThat(fila(id).get("ESTADO_SOLICITUD")).isEqualTo("PENDIENTE");
    }

    @Test
    void motivoInvalido_responde400() throws Exception {
        long id = crearPedido();
        mockMvc.perform(post("/api/solicitudes/" + id + "/no-cotizable")
                        .with(user(jefe).roles("JEFE_ADMINISTRATIVO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("INVENTADO", MENSAJE)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(
                        "El motivo debe ser PRODUCTO_NO_ENCONTRADO, SIN_PROVEEDOR, "
                                + "NO_IMPORTABLE, DESCONTINUADO, CLIENTE_NO_RESPONDE u OTRO"));
        assertThat(fila(id).get("ESTADO_SOLICITUD")).isEqualTo("PENDIENTE");
    }

    @Test
    void estadosFinales_responden409() throws Exception {
        long id = crearPedido();
        for (String estado : List.of("COTIZADA", "RECHAZADA", "CANCELADA")) {
            jdbc.update("UPDATE solicitud_cotizacion SET estado_solicitud = ? WHERE id_solicitud = ?", estado, id);
            em.clear();
            mockMvc.perform(post("/api/solicitudes/" + id + "/no-cotizable")
                            .with(user(jefe).roles("JEFE_ADMINISTRATIVO"))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(cuerpo("SIN_PROVEEDOR", MENSAJE)))
                    .andExpect(status().isConflict());
            assertThat(fila(id).get("ESTADO_SOLICITUD")).isEqualTo(estado);
            assertThat(fila(id).get("MOTIVO_NO_COTIZABLE")).isNull();
        }
    }

    @Test
    void solicitudAjenaOSinPermiso_noLaMarca() throws Exception {
        long id = crearPedido();
        dejarEnEspera(id, datos.idUsuario(asistente));
        String otro = datos.nuevoInterno("ASISTENTE_LOGISTICO");

        mockMvc.perform(post("/api/solicitudes/" + id + "/no-cotizable")
                        .with(user(otro).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("DESCONTINUADO", MENSAJE)))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/solicitudes/" + id + "/no-cotizable")
                        .with(user(cliente).roles("CLIENTE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("DESCONTINUADO", MENSAJE)))
                .andExpect(status().isForbidden());

        assertThat(fila(id).get("ESTADO_SOLICITUD")).isEqualTo("EN_ESPERA_TERCERO");

        mockMvc.perform(post("/api/solicitudes/" + id + "/no-cotizable")
                        .with(user(jefe).roles("JEFE_ADMINISTRATIVO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("DESCONTINUADO", MENSAJE)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("RECHAZADA"))
                .andExpect(jsonPath("$.motivoNoCotizable").value("DESCONTINUADO"));
    }

    private static String cuerpo(String motivo, String mensaje) {
        return "{\"motivo\":\"" + motivo + "\",\"mensajeCliente\":\"" + mensaje + "\"}";
    }

    private long crearPedido() throws Exception {
        String cuerpo = mockMvc.perform(post("/api/solicitudes").with(user(cliente).roles("CLIENTE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"canal":"PORTAL","asunto":"Filtros",
                                 "items":[{"descripcion":"Filtro","cantidad":1,"marcaTexto":"CAT","numeroParte":"1R-0750"}]}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return Long.parseLong(cuerpo.replaceAll(".*\"idSolicitud\":(\\d+).*", "$1"));
    }

    private void dejarEnEspera(long id, Long idAsignado) {
        jdbc.update("UPDATE solicitud_cotizacion SET estado_solicitud = 'EN_ESPERA_TERCERO', pausada_desde = ?, "
                        + "motivo_pausa = 'Proveedor', fecha_estimada_tercero = ?, id_usuario_asignado = ? "
                        + "WHERE id_solicitud = ?",
                Timestamp.valueOf(LocalDateTime.now()), java.sql.Date.valueOf(LocalDate.now().plusDays(3)),
                idAsignado, id);
        em.clear();
    }

    private Map<String, Object> fila(long id) {
        em.flush();
        return jdbc.queryForMap("SELECT * FROM solicitud_cotizacion WHERE id_solicitud = ?", id);
    }

    private List<String> eventos(long id) {
        em.flush();
        return jdbc.queryForList("SELECT tipo_evento FROM solicitud_evento WHERE id_solicitud = ? ORDER BY id_evento",
                String.class, id);
    }
}
