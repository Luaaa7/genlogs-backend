package com.genlogs.app.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.genlogs.app.model.Moneda;
import com.genlogs.app.repository.MonedaRepository;
import com.genlogs.app.support.ClientesDePrueba;

import jakarta.persistence.EntityManager;

/**
 * Costo hallado por ítem: puesto en Lima, una sola referencia vigente,
 * y el plazo COMUN pasa a IMPORTADO sin sumar reclasificaciones.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@Import(ClientesDePrueba.class)
class CostoItemSolicitudTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private EntityManager em;
    @Autowired private ClientesDePrueba datos;
    @Autowired private MonedaRepository monedas;

    private String asistente;
    private String cliente;

    @BeforeEach
    void preparar() {
        asistente = datos.nuevoInterno("ASISTENTE_LOGISTICO");
        cliente = datos.nuevoCliente();
        guardarMoneda("USD", "Dólar costo ítem", "US$");
        guardarMoneda("PEN", "Sol costo ítem", "S/");
    }

    @Test
    void costoPuestoEnLimaQuedaVigenteYElAnteriorSeDescarta() throws Exception {
        long id = crearPedidoEnRevision();
        long item = primerItem(id);

        mockMvc.perform(put(ruta(id, item)).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("eBay", null, "100.00", "USD", "3.8000", "10", "2", "3", "NACIONAL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tieneCosto").value(true))
                .andExpect(jsonPath("$.fuente").value("EBAY"))
                .andExpect(jsonPath("$.moneda").value("USD"))
                .andExpect(jsonPath("$.origen").value("NACIONAL"))
                .andExpect(jsonPath("$.costoPuestoLima").value(395.0));

        mockMvc.perform(put(ruta(id, item)).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("Proveedor local", null, "50.00", "PEN", null, "5", null, null, "NACIONAL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fuente").value("PROVEEDOR"))
                .andExpect(jsonPath("$.moneda").value("PEN"))
                .andExpect(jsonPath("$.costoPuestoLima").value(55.0));

        em.flush();
        List<Map<String, Object>> refs = jdbc.queryForList(
                "SELECT estado, costo_puesto_lima FROM historial_sourcing WHERE id_solicitud_item = ? ORDER BY id_sourcing",
                item);
        assertThat(refs).hasSize(2);
        assertThat(texto(refs.get(0), "estado")).isEqualTo("DESCARTADO");
        assertThat(new BigDecimal(texto(refs.get(0), "costo_puesto_lima"))).isEqualByComparingTo("395.00");
        assertThat(texto(refs.get(1), "estado")).isEqualTo("UTIL");
        assertThat(new BigDecimal(texto(refs.get(1), "costo_puesto_lima"))).isEqualByComparingTo("55.00");
    }

    @Test
    void importadoPasaElPlazoAImportadoSinSumarReclasificacion() throws Exception {
        long id = crearPedidoEnRevision();
        Object limiteComun = fila(id).get(clave(fila(id), "fecha_limite_interna"));

        mockMvc.perform(put(ruta(id, primerItem(id))).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("Mercado Libre", null, "20.00", "PEN", null, null, null, null, "IMPORTADO")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.origen").value("IMPORTADO"))
                .andExpect(jsonPath("$.tieneCosto").value(true));

        Map<String, Object> s = fila(id);
        assertThat(texto(s, "tipo_plazo")).isEqualTo("IMPORTADO");
        assertThat(((Number) col(s, "reclasificaciones")).intValue()).isZero();
        assertThat(col(s, "fecha_limite_interna")).isNotEqualTo(limiteComun);
        assertThat(eventos(id)).contains("PLAZO_AUTO").doesNotContain("RECLASIFICA");
    }

    @Test
    void nacionalNoCambiaElPlazoComun() throws Exception {
        long id = crearPedidoEnRevision();

        mockMvc.perform(put(ruta(id, primerItem(id))).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("Otro", "Feria local", "12.00", "PEN", null, null, null, null, "NACIONAL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fuente").value("OTRO"))
                .andExpect(jsonPath("$.fuenteDetalle").value("Feria local"));

        assertThat(texto(fila(id), "tipo_plazo")).isEqualTo("COMUN");
        assertThat(eventos(id)).doesNotContain("PLAZO_AUTO");
    }

    @Test
    void sinCostoElItemLoDice() throws Exception {
        long id = crearPedidoEnRevision();
        mockMvc.perform(get("/api/solicitudes/" + id + "/items").with(user(asistente).roles("ASISTENTE_LOGISTICO")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].tieneCosto").value(false))
                .andExpect(jsonPath("$[0].idSourcing").value(nullValue()));
    }

    @Test
    void pendienteOEnEsperaResponde409() throws Exception {
        long pendiente = crearPedido();
        mockMvc.perform(put(ruta(pendiente, primerItem(pendiente))).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("Amazon", null, "10", "PEN", null, null, null, null, "NACIONAL")))
                .andExpect(status().isConflict());
    }

    @Test
    void elClienteNoRegistraElCosto() throws Exception {
        long id = crearPedidoEnRevision();
        mockMvc.perform(put(ruta(id, primerItem(id))).with(user(cliente).roles("CLIENTE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("Amazon", null, "10", "PEN", null, null, null, null, "NACIONAL")))
                .andExpect(status().isForbidden());
    }

    @Test
    void otroSinNombreResponde400() throws Exception {
        long id = crearPedidoEnRevision();
        mockMvc.perform(put(ruta(id, primerItem(id))).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("Otro", "  ", "10", "PEN", null, null, null, null, "NACIONAL")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void mercadoLibreSeGuardaYAliExpressYaNoSeAcepta() throws Exception {
        long id = crearPedidoEnRevision();
        long item = primerItem(id);
        mockMvc.perform(put(ruta(id, item)).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("MERCADO_LIBRE", null, "29.90", "PEN", null, null, null, null, "NACIONAL")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fuente").value("MERCADO_LIBRE"));

        mockMvc.perform(put(ruta(id, item)).with(user(asistente).roles("ASISTENTE_LOGISTICO"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(cuerpo("AliExpress", null, "10", "PEN", null, null, null, null, "NACIONAL")))
                .andExpect(status().isBadRequest());
    }

    private void guardarMoneda(String codigo, String nombre, String simbolo) {
        if (monedas.findByCodigoMoneda(codigo).isPresent()) {
            return;
        }
        Moneda moneda = new Moneda();
        moneda.setCodigoMoneda(codigo);
        moneda.setNombreMoneda(nombre);
        moneda.setSimbolo(simbolo);
        moneda.setUserCreate("test");
        moneda.setProcessCreate("TEST");
        moneda.setStatus("A");
        monedas.save(moneda);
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

    private long crearPedidoEnRevision() throws Exception {
        long id = crearPedido();
        mockMvc.perform(patch("/api/solicitudes/" + id + "/iniciar").with(user(asistente).roles("ASISTENTE_LOGISTICO")))
                .andExpect(status().isOk());
        return id;
    }

    private long primerItem(long idSolicitud) {
        em.flush();
        return jdbc.queryForObject(
                "SELECT MIN(id_solicitud_item) FROM solicitud_item WHERE id_solicitud = ?", Long.class, idSolicitud);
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

    private static String ruta(long id, long item) {
        return "/api/solicitudes/" + id + "/items/" + item + "/costo";
    }

    private static String cuerpo(String fuente, String detalle, String precio, String moneda, String tipoCambio,
            String flete, String seguro, String aduana, String origen) {
        return "{\"fuente\":\"" + fuente + "\","
                + (detalle == null ? "" : "\"fuenteDetalle\":\"" + detalle + "\",")
                + "\"precio\":" + precio + ",\"moneda\":\"" + moneda + "\","
                + (tipoCambio == null ? "" : "\"tipoCambio\":" + tipoCambio + ",")
                + (flete == null ? "" : "\"flete\":" + flete + ",")
                + (seguro == null ? "" : "\"seguro\":" + seguro + ",")
                + (aduana == null ? "" : "\"aduana\":" + aduana + ",")
                + "\"origen\":\"" + origen + "\"}";
    }

    private static String texto(Map<String, Object> fila, String nombre) {
        Object valor = col(fila, nombre);
        return valor == null ? null : valor.toString();
    }

    private static Object col(Map<String, Object> fila, String nombre) {
        for (Map.Entry<String, Object> entrada : fila.entrySet()) {
            if (entrada.getKey().equalsIgnoreCase(nombre)) {
                return entrada.getValue();
            }
        }
        return null;
    }

    private static String clave(Map<String, Object> fila, String nombre) {
        for (String key : fila.keySet()) {
            if (key.equalsIgnoreCase(nombre)) {
                return key;
            }
        }
        return nombre;
    }
}
