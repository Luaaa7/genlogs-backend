package com.genlogs.app.fuentes.lectores;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ApifyClienteTest {

    @Test
    void sinTokenNoEstaConfigurado() {
        assertFalse(new ApifyCliente("").configurado());
        assertFalse(new ApifyCliente(null).configurado());
        assertTrue(new ApifyCliente("abc").configurado());
    }

    @Test
    void normalizaElNumeroDeParte() {
        assertEquals("1r0750", ApifyCliente.normalizar("1R-0750"));
        assertEquals("lf3000", ApifyCliente.normalizar(" LF 3000 "));
        assertNull(ApifyCliente.normalizar("--"));
    }

    @Test
    void soloPasanTitulosConElNumeroDeParte() {
        String clave = ApifyCliente.normalizar("1R-0750");
        assertTrue(ApifyCliente.relevante("Filtro de aceite CAT 1R0750 original", clave));
        assertTrue(ApifyCliente.relevante("Filtro CAT 1r-0750", clave));
        assertFalse(ApifyCliente.relevante("Batidora Raf 4 en 1", clave));
        assertFalse(ApifyCliente.relevante("Teclado K552rgb-1r-sp", clave));
    }

    @Test
    void sinNumeroDeParteNoFiltra() {
        assertTrue(ApifyCliente.relevante("Cualquier producto", null));
    }

    @Test
    void precioSinCerosDeMas() {
        assertEquals("29.9", ApifyCliente.precio(29.9));
        assertEquals("90", ApifyCliente.precio(90));
        assertNull(ApifyCliente.precio(null));
    }

    @Test
    void reconoceLasCorridasTerminadas() {
        assertTrue(ApifyCliente.terminado("SUCCEEDED"));
        assertTrue(ApifyCliente.terminado("TIMED-OUT"));
        assertFalse(ApifyCliente.terminado("RUNNING"));
        assertFalse(ApifyCliente.terminado(null));
    }

    @Test
    void fichasDeFiltraYSaltaIncompletos() {
        List<?> items = List.of(
                Map.of("title", "Filtro De Petroleo Fleetguard Ff5380 Cummins", "url", "https://a", "price", 29.9, "currency", "PEN"),
                Map.of("title", "Batidora Raf 4 en 1", "url", "https://b", "price", 107.5),
                Map.of("title", "Filtro FF5380 sin enlace"));
        assertEquals(1, ApifyCliente.fichasDe(items, "FF5380").size());
        assertEquals(0, ApifyCliente.fichasDe(null, "FF5380").size());
    }
}