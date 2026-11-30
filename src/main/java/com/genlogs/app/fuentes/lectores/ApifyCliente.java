package com.genlogs.app.fuentes.lectores;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import com.genlogs.app.fuentes.config.FichaFuente;
import com.genlogs.app.fuentes.config.ResultadoLectura;

/**
 * Consulta Mercado Libre Peru a traves de Apify (actor mercadolibre-search-scraper).
 * Solo se usa si existe APIFY_TOKEN. La API publica de busqueda de Mercado Libre responde 403.
 * Espera como maximo ESPERA_SEGUNDOS: si el actor sigue (busca una 2.a pagina cuando hay pocas
 * publicaciones), se detiene y se usan las fichas que ya encontro. Asi la busqueda no falla por tiempo.
 * Filtra por relevancia: si se busca por N.o de parte, solo quedan los titulos que lo contienen.
 */
@Component
public class ApifyCliente {

    private static final Logger log = LoggerFactory.getLogger(ApifyCliente.class);

    static final String API = "https://api.apify.com/v2";
    static final String ACTOR = "khadinakbar~mercadolibre-search-scraper";
    static final String PAIS = "PE";
    static final String MONEDA = "PEN";
    static final int MAX_RESULTADOS = 10;
    static final int LARGO_MINIMO = 3;
    static final int ESPERA_SEGUNDOS = 30;
    static final Set<String> TERMINADOS = Set.of("SUCCEEDED", "FAILED", "ABORTED", "TIMED-OUT");

    private final String token;
    private final RestTemplate http;

    public ApifyCliente(@Value("${genlogs.fuentes.apify.token:}") String token) {
        this.token = token == null ? "" : token.trim();
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(5000);
        fabrica.setReadTimeout((ESPERA_SEGUNDOS + 15) * 1000);
        this.http = new RestTemplate(fabrica);
    }

    public boolean configurado() {
        return !token.isBlank();
    }

    /**
     * @param texto       lo que se escribe en el buscador (marca + N.o de parte, GTIN o palabras)
     * @param numeroParte N.o de parte para filtrar por relevancia; null si la busqueda no es por N.o de parte
     */
    public ResultadoLectura buscar(String texto, String numeroParte) {
        if (texto == null || texto.isBlank()) {
            return ResultadoLectura.sinResultados();
        }
        Map<String, Object> cuerpo = Map.of(
                "searchQueries", List.of(texto.trim()),
                "country", PAIS,
                "maxResults", MAX_RESULTADOS,
                "sort", "relevance",
                "condition", "any");
        HttpHeaders cabeceras = cabeceras();
        cabeceras.setContentType(MediaType.APPLICATION_JSON);
        try {
            Map<?, ?> respuesta = http.postForObject(
                    URI.create(API + "/acts/" + ACTOR + "/runs?waitForFinish=" + ESPERA_SEGUNDOS),
                    new HttpEntity<>(cuerpo, cabeceras), Map.class);
            Map<?, ?> corrida = null;
            if (respuesta != null && respuesta.get("data") instanceof Map<?, ?> datos) {
                corrida = datos;
            }
            if (corrida == null) {
                return ResultadoLectura.error("Apify no devolvio datos.", true);
            }
            String idCorrida = texto(corrida.get("id"));
            String estado = texto(corrida.get("status"));
            String dataset = texto(corrida.get("defaultDatasetId"));
            if (!terminado(estado) && idCorrida != null) {
                log.info("Mercado Libre tardo mas de {} s; se usan las fichas ya encontradas", ESPERA_SEGUNDOS);
                abortar(idCorrida);
            }
            if (dataset == null) {
                return ResultadoLectura.sinResultados();
            }
            List<?> items = http.exchange(
                    URI.create(API + "/datasets/" + dataset + "/items?clean=true&format=json"),
                    HttpMethod.GET, new HttpEntity<>(cabeceras()), List.class).getBody();
            List<FichaFuente> fichas = fichasDe(items, numeroParte);
            if (fichas.isEmpty() && "FAILED".equals(estado)) {
                return ResultadoLectura.error("Mercado Libre no respondio; intenta de nuevo.", true);
            }
            return fichas.isEmpty() ? ResultadoLectura.sinResultados() : ResultadoLectura.ok(fichas);
        } catch (HttpStatusCodeException e) {
            int codigo = e.getStatusCode().value();
            log.warn("Apify respondio {} para Mercado Libre", codigo);
            if (codigo == 401 || codigo == 403) {
                return ResultadoLectura.error("Apify rechazo el token: revisa APIFY_TOKEN en Render.", false);
            }
            if (codigo == 402) {
                return ResultadoLectura.error("Se acabo el credito del mes en Apify.", false);
            }
            return ResultadoLectura.error("Apify respondio con estado " + codigo + ".", true);
        } catch (RestClientException e) {
            log.warn("Apify no responde para Mercado Libre: {}", e.getMessage());
            return ResultadoLectura.error("Apify no responde; intenta de nuevo.", true);
        }
    }

    private HttpHeaders cabeceras() {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(token);
        return h;
    }

    /** Detiene la corrida que sigue buscando; las fichas que ya guardo quedan en su dataset. */
    private void abortar(String idCorrida) {
        try {
            http.postForObject(URI.create(API + "/actor-runs/" + idCorrida + "/abort"),
                    new HttpEntity<>(cabeceras()), Map.class);
        } catch (RestClientException e) {
            log.warn("No se pudo detener la corrida de Apify: {}", e.getMessage());
        }
    }

    static boolean terminado(String estado) {
        return estado != null && TERMINADOS.contains(estado);
    }

    /** Convierte los items de Apify en fichas: salta los incompletos y los que no tienen el N.o de parte. */
    static List<FichaFuente> fichasDe(List<?> items, String numeroParte) {
        List<FichaFuente> fichas = new ArrayList<>();
        if (items == null) {
            return fichas;
        }
        String clave = normalizar(numeroParte);
        for (Object o : items) {
            if (!(o instanceof Map<?, ?> item)) {
                continue;
            }
            String nombre = texto(item.get("title"));
            String enlace = texto(item.get("url"));
            if (nombre == null || enlace == null || !relevante(nombre, clave)) {
                continue;
            }
            String moneda = texto(item.get("currency"));
            fichas.add(new FichaFuente(nombre, null, precio(item.get("price")),
                    moneda != null ? moneda : MONEDA, texto(item.get("thumbnail")), enlace));
        }
        return fichas;
    }

    /** El titulo sirve si contiene el N.o de parte, sin importar espacios, guiones o mayusculas. */
    static boolean relevante(String titulo, String clave) {
        if (clave == null || clave.length() < LARGO_MINIMO) {
            return true;
        }
        String t = normalizar(titulo);
        return t != null && t.contains(clave);
    }

    /** "1R-0750" -> "1r0750". */
    static String normalizar(String valor) {
        if (valor == null) {
            return null;
        }
        String s = valor.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return s.isEmpty() ? null : s;
    }

    static String precio(Object valor) {
        if (valor instanceof Number n) {
            return new BigDecimal(n.toString()).toPlainString();
        }
        return texto(valor);
    }

    private static String texto(Object valor) {
        if (valor == null) {
            return null;
        }
        String s = String.valueOf(valor).trim();
        return s.isEmpty() ? null : s;
    }
}
