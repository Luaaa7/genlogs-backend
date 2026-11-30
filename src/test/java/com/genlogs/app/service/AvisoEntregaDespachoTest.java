package com.genlogs.app.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.genlogs.app.enums.RolSistema;
import com.genlogs.app.enums.TipoAviso;
import com.genlogs.app.model.Cliente;
import com.genlogs.app.model.Cotizacion;
import com.genlogs.app.model.Despacho;
import com.genlogs.app.model.OrdenCompra;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.UsuarioRepository;

/**
 * Cuando un despacho pasa a ENTREGADO: aviso en la campana a la Asistente Administrativa (para marcar la orden Atendida)
 * y al Jefe Administrativo, y correo a los usuarios del cliente. Un fallo de aviso no frena la entrega.
 */
@ExtendWith(MockitoExtension.class)
class AvisoEntregaDespachoTest {

    @Mock private NotificacionService notificaciones;
    @Mock private UsuarioRepository usuarios;
    @Mock private PlatformTransactionManager transacciones;

    private AvisoEntregaDespacho aviso;
    private Despacho despacho;

    @BeforeEach
    void preparar() {
        aviso = new AvisoEntregaDespacho(notificaciones, usuarios, transacciones);
        Cliente cliente = new Cliente();
        cliente.setIdCliente(10L);
        Cotizacion cotizacion = new Cotizacion();
        cotizacion.setIdCotizacion(3L);
        cotizacion.setCliente(cliente);
        OrdenCompra orden = new OrdenCompra();
        orden.setIdOrdenCompra(8L);
        orden.setNumeroOrdenCompra("0047-10");
        orden.setCotizacion(cotizacion);
        despacho = new Despacho();
        despacho.setIdDespacho(2L);
        despacho.setOrdenCompra(orden);
        despacho.setCotizacion(cotizacion);
    }

    @Test
    void avisaALaAsistenteAdministrativaConElEnlaceAlDespacho() {
        aviso.entregado(despacho);

        verify(notificaciones).avisarRol(eq(RolSistema.ASISTENTE_ADMINISTRATIVO), eq(TipoAviso.DESPACHO_ENTREGADO),
                contains("0047-10"), contains("Atendida"), eq("/despachos/2"), eq(false));
    }

    @Test
    void avisaAlJefeAdministrativo() {
        aviso.entregado(despacho);

        verify(notificaciones).avisarRol(eq(RolSistema.JEFE_ADMINISTRATIVO), eq(TipoAviso.DESPACHO_ENTREGADO),
                contains("0047-10"), any(), eq("/despachos/2"), eq(false));
    }

    @Test
    void alClienteLeLlegaUnCorreoACadaUsuarioConCorreo() {
        Usuario ana = usuarioCliente("ana@cliente.test", "Ana");
        Usuario sinCorreo = usuarioCliente(null, "Sin correo");
        when(usuarios.findByCliente_IdClienteAndStatus(10L, "A")).thenReturn(List.of(ana, sinCorreo));

        aviso.entregado(despacho);

        verify(notificaciones).enviarCorreoCliente(eq("ana@cliente.test"), eq("Ana"), contains("entregado"),
                contains("0047-10"));
        verify(notificaciones, never()).enviarCorreoCliente(eq(null), any(), any(), any());
    }

    @Test
    void siFallaElAvisoInternoElCorreoAlClienteSale() {
        doThrow(new RuntimeException("sin conexión")).when(notificaciones)
                .avisarRol(eq(RolSistema.ASISTENTE_ADMINISTRATIVO), any(), any(), any(), any(), anyBoolean());
        when(usuarios.findByCliente_IdClienteAndStatus(10L, "A"))
                .thenReturn(List.of(usuarioCliente("ana@cliente.test", "Ana")));

        assertDoesNotThrow(() -> aviso.entregado(despacho));

        verify(notificaciones).avisarRol(eq(RolSistema.JEFE_ADMINISTRATIVO), any(), any(), any(), any(), anyBoolean());
        verify(notificaciones).enviarCorreoCliente(eq("ana@cliente.test"), any(), any(), any());
    }

    @Test
    void siFallaElCorreoDelClienteNoSeRompeNada() {
        when(usuarios.findByCliente_IdClienteAndStatus(10L, "A"))
                .thenReturn(List.of(usuarioCliente("ana@cliente.test", "Ana")));
        doThrow(new RuntimeException("correo caído")).when(notificaciones)
                .enviarCorreoCliente(any(), any(), any(), any());

        assertDoesNotThrow(() -> aviso.entregado(despacho));
    }

    @AfterEach
    void limpiarSincronizacion() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void conUnaTransaccionAbiertaNoAvisaHastaQueSeConfirma() {
        TransactionSynchronizationManager.initSynchronization();
        when(usuarios.findByCliente_IdClienteAndStatus(10L, "A"))
                .thenReturn(List.of(usuarioCliente("ana@cliente.test", "Ana")));

        aviso.entregado(despacho);

        verifyNoInteractions(notificaciones);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(notificaciones).avisarRol(eq(RolSistema.ASISTENTE_ADMINISTRATIVO), any(), any(), any(), any(), anyBoolean());
        verify(notificaciones).avisarRol(eq(RolSistema.JEFE_ADMINISTRATIVO), any(), any(), any(), any(), anyBoolean());
        verify(notificaciones).enviarCorreoCliente(eq("ana@cliente.test"), any(), any(), any());
    }

    @Test
    void siLaTransaccionSeRevierteNoSeAvisaANadie() {
        TransactionSynchronizationManager.initSynchronization();

        aviso.entregado(despacho);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

        verifyNoInteractions(notificaciones);
        verifyNoInteractions(usuarios);
    }

    @Test
    void despuesDelCommitSeUsanLosDatosGuardadosAntesYNoLasRelaciones() {
        TransactionSynchronizationManager.initSynchronization();

        aviso.entregado(despacho);
        // Tras el commit la sesión se cierra: las relaciones LAZY ya no cargan.
        despacho.setOrdenCompra(null);
        despacho.setCotizacion(null);
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);

        verify(notificaciones).avisarRol(eq(RolSistema.ASISTENTE_ADMINISTRATIVO), any(), contains("0047-10"), any(),
                eq("/despachos/2"), eq(false));
        verify(usuarios).findByCliente_IdClienteAndStatus(10L, "A");
    }

    @Test
    void cadaAvisoInternoVaEnSuPropiaTransaccion() {
        aviso.entregado(despacho);

        ArgumentCaptor<TransactionDefinition> definicion = ArgumentCaptor.forClass(TransactionDefinition.class);
        verify(transacciones, atLeast(2)).getTransaction(definicion.capture());
        definicion.getAllValues().forEach(d ->
                assertEquals(TransactionDefinition.PROPAGATION_REQUIRES_NEW, d.getPropagationBehavior()));
    }

    private static Usuario usuarioCliente(String correo, String nombres) {
        Usuario u = new Usuario();
        u.setCorreo(correo);
        u.setNombres(nombres);
        return u;
    }
}
