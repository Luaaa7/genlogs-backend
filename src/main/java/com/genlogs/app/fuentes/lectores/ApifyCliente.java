package com.genlogs.app.fuentes.lectores;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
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
 * Filtra por relevancia: si se busca por N.o de parte, solo quedan los titulos que lo contienen.
 */
@Component
public class ApifyCliente {

    private static final Logger log = LoggerFactory.getLogger(ApifyCliente.class);

    static final String URL = "https://api.apify.com/v2/acts/khadinakbar~mercadolibre-search-scraper/run-sync-get-dataset-items";
    static final String PAIS = "PE";
    static final String MONEDA = "PEN";
    static final int MAX_RESULTADOS = 10;
    static final int LARGO_MINIMO = 3;

    private final String token;
    private final RestTemplate http;

    public ApifyCliente(@Value("${genlogs.fuentes.apify.token:}") String token) {
        this.token = token == null ? "" : token.trim();
        SimpleClientHttpRequestFactory fabrica = new SimpleClientHttpRequestFactory();
        fabrica.setConnectTimeout(5000);
        fabrica.setReadTimeout(90000);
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
        HttpHeaders cabeceras = new HttpHeaders();
        cabeceras.setContentType(MediaType.APPLICATION_JSON);
        cabeceras.setBearerAuth(token);
        try {
            List<?> items = http.postForObject(URI.create(URL), new HttpEntity<>(cuerpo, cabeceras), List.class);
            if (items == null || items.isEmpty()) {
                return ResultadoLectura.sinResultados();
            }
            String clave = normalizar(numeroParte);
            List<FichaFuente> fichas = new ArrayList<>();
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
            return fichas.isEmpty() ? ResultadoLectura.sinResultados() : ResultadoLectura.ok(fichas);
        } catch (HttpStatusCodeException e) {
            int estado = e.getStatusCode().value();
            log.warn("Apify respondio {} para Mercado Libre", estado);
            if (estado == 401 || estado == 403) {
                return ResultadoLectura.error("Apify rechazo el token: revisa APIFY_TOKEN en Render.", false);
            }
            if (estado == 402) {
                return ResultadoLectura.error("Se acabo el credito del mes en Apify.", false);
            }
            if (estado == 408) {
                return ResultadoLectura.error("Mercado Libre tardo demasiado; intenta de nuevo.", true);
            }
            return ResultadoLectura.error("Apify respondio con estado " + estado + ".", true);
        } catch (RestClientException e) {
            log.warn("Apify no responde para Mercado Libre: {}", e.getMessage());
            return ResultadoLectura.error("Apify no responde; intenta de nuevo.", true);
        }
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