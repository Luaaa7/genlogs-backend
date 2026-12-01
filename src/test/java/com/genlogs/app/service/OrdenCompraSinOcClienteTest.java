package com.genlogs.app.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.genlogs.app.dto.ConfirmarOcRequest;
import com.genlogs.app.dto.OrdenCompraResponse;
import com.genlogs.app.model.Cliente;
import com.genlogs.app.model.Cotizacion;
import com.genlogs.app.model.EstadoOrdenCompra;
import com.genlogs.app.model.Moneda;
import com.genlogs.app.model.OrdenCompra;
import com.genlogs.app.model.Tercero;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.CotizacionRepository;
import com.genlogs.app.repository.CotizacionRepository.TotalesCotizacionProjection;
import com.genlogs.app.repository.OrdenCompraRepository;
import com.genlogs.app.repository.UsuarioRepository;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

/**
 * v3.4 (BPMN 3, OC_SinOC): un cliente que no emite OC (opción A del grupo: con DNI viene marcado,
 * con RUC es opcional). La orden se confirma con la aceptación de la cotización como respaldo, así
 * el despacho deja de quedar trabado. Las mineras siguen con su número y monto.
 */
@ExtendWith(MockitoExtension.class)
class OrdenCompraSinOcClienteTest {

    private static final Validator VALIDADOR = Validation.buildDefaultValidatorFactory().getValidator();

    @Mock private OrdenCompraRepository ordenes;
    @Mock private CotizacionRepository cotizaciones;
    @Mock private UsuarioRepository usuarios;
    @Mock private SeguimientoOrdenCompraService seguimientos;

    private OrdenCompra orden;
    private Usuario ana;

    @BeforeEach
    void setUp() {
        ana = new Usuario();
        ana.setIdUsuario(9L);
        ana.setNombreUsuario("ana");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("ana", "n/a", List.of()));
        orden = orden("USD");
        lenient().when(ordenes.findById(1L)).thenReturn(Optional.of(orden));
        lenient().when(ordenes.save(any())).thenAnswer(inv -> inv.getArgument(0));
        lenient().when(usuarios.findByNombreUsuario("ana")).thenReturn(Optional.of(ana));
        TotalesCotizacionProjection totales = org.mockito.Mockito.mock(TotalesCotizacionProjection.class);
        lenient().when(totales.getTotal()).thenReturn(new BigDecimal("1180.00"));
        lenient().when(cotizaciones.findTotalesByCotizacion(3L)).thenReturn(Optional.of(totales));
    }

    @AfterEach
    void limpiar() {
        SecurityContextHolder.clearContext();
    }

    private OrdenCompraService servicio() {
        return new OrdenCompraService(ordenes, cotizaciones, null, null, usuarios, null, null, null, null, seguimientos);
    }

    private static ConfirmarOcRequest sinOc() {
        ConfirmarOcRequest r = new ConfirmarOcRequest();
        r.setSinOcCliente(true);
        return r;
    }

    @Test
    void sinOcDelClienteConfirmaConElTotalDeLaCotizacionYSinNumero() {
        OrdenCompraResponse respuesta = servicio().confirmar(1L, sinOc());

        assertNull(orden.getNumeroOcCliente(), "no se inventa un número de OC");
        assertEquals(0, new BigDecimal("1180.00").compareTo(orden.getMontoOcCliente()), "monto según la cotización");
        assertEquals("USD", orden.getMonedaOcCliente(), "moneda de la cotización");
        assertEquals(9L, orden.getOcConfirmadaPor().getIdUsuario(), "queda quién lo marcó");
        assertTrue(respuesta.getOcConfirmada(), "la orden queda confirmada: ya se puede registrar el despacho");
        assertTrue(respuesta.getSinOcCliente());
        assertNull(respuesta.getAvisoMonto(), "sin OC no hay diferencia de monto que avisar");
    }

    @Test
    void elSeguimientoDiceQueElRespaldoEsLaAceptacionDeLaCotizacion() {
        servicio().confirmar(1L, sinOc());

        ArgumentCaptor<String> comentario = ArgumentCaptor.forClass(String.class);
        verify(seguimientos).registrar(eq(orden), any(), eq(ana), eq("OC_CLIENTE"), comentario.capture());
        assertTrue(comentario.getValue().contains("no emite OC"), comentario.getValue());
        assertTrue(comentario.getValue().contains("COT-3"), comentario.getValue());
        assertTrue(comentario.getValue().contains("según la cotización"), comentario.getValue());
    }

    @Test
    void siDespuesLlegaLaOcSeConfirmaNormalYDejaDeSerSinOc() {
        servicio().confirmar(1L, sinOc());
        ConfirmarOcRequest conOc = new ConfirmarOcRequest();
        conOc.setNumeroOc("4500012345");
        conOc.setMonto(new BigDecimal("1180.00"));
        conOc.setMoneda("USD");

        OrdenCompraResponse respuesta = servicio().confirmar(1L, conOc);

        assertEquals("4500012345", orden.getNumeroOcCliente());
        assertFalse(respuesta.getSinOcCliente());
    }

    @Test
    void conOcSeSiguenPidiendoNumeroYMonto() {
        Set<ConstraintViolation<ConfirmarOcRequest>> errores = VALIDADOR.validate(new ConfirmarOcRequest());
        List<String> mensajes = errores.stream().map(ConstraintViolation::getMessage).toList();
        assertTrue(mensajes.contains("Indica el número de la OC del cliente"), mensajes.toString());
        assertTrue(mensajes.contains("Indica el monto de la OC del cliente"), mensajes.toString());
    }

    @Test
    void sinOcNoPideNumeroNiMonto() {
        assertTrue(VALIDADOR.validate(sinOc()).isEmpty());
    }

    @Test
    void unaOrdenConfirmadaConSuOcNoSeMarcaComoSinOc() {
        ConfirmarOcRequest conOc = new ConfirmarOcRequest();
        conOc.setNumeroOc("4500012345");
        conOc.setMonto(new BigDecimal("1180.00"));

        OrdenCompraResponse respuesta = servicio().confirmar(1L, conOc);

        assertTrue(respuesta.getOcConfirmada());
        assertFalse(respuesta.getSinOcCliente());
    }

    private static OrdenCompra orden(String codigoMoneda) {
        Tercero tercero = new Tercero();
        tercero.setRazonSocial("Juan Pérez");
        Cliente cliente = new Cliente();
        cliente.setTercero(tercero);
        Moneda moneda = new Moneda();
        moneda.setCodigoMoneda(codigoMoneda);
        Cotizacion cotizacion = new Cotizacion();
        cotizacion.setIdCotizacion(3L);
        cotizacion.setCodigoCotizacion("COT-3");
        cotizacion.setCliente(cliente);
        cotizacion.setMoneda(moneda);
        EstadoOrdenCompra estado = new EstadoOrdenCompra();
        estado.setCodigoEstado("RECIBIDA");
        estado.setNombreEstado("Recibida");
        estado.setEsFinal(false);
        OrdenCompra orden = new OrdenCompra();
        orden.setIdOrdenCompra(1L);
        orden.setCotizacion(cotizacion);
        orden.setEstadoOrdenCompra(estado);
        orden.setNumeroOrdenCompra("0001-10");
        return orden;
    }
}
