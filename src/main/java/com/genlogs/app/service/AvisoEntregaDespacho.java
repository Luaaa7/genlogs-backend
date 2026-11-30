package com.genlogs.app.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.genlogs.app.enums.RolSistema;
import com.genlogs.app.enums.TipoAviso;
import com.genlogs.app.model.Despacho;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.UsuarioRepository;

/**
 * Cuando un despacho pasa a ENTREGADO: aviso en la campana a la Asistente Administrativa (para que marque
 * la orden Atendida y se emita la factura) y al Jefe Administrativo, y un correo a los usuarios del cliente
 * (el cliente no tiene campana).
 *
 * <p>Los avisos salen DESPUÉS del commit de la entrega: si la entrega se revierte no se avisa nada, y un
 * fallo de aviso ya no puede deshacerla. Como al terminar el commit las relaciones LAZY ya no cargan, los
 * datos (orden, despacho, cliente) se leen antes. Cada aviso interno corre en su propia transacción
 * (REQUIRES_NEW): dentro de afterCommit una transacción normal se uniría a la que ya terminó y no se guardaría.
 * Cada aviso va por separado: si uno falla, los demás salen.
 */
@Component
public class AvisoEntregaDespacho {

    private static final Logger log = LoggerFactory.getLogger(AvisoEntregaDespacho.class);

    private final NotificacionService notificaciones;
    private final UsuarioRepository usuarios;
    private final TransactionTemplate nuevaTransaccion;

    public AvisoEntregaDespacho(NotificacionService notificaciones, UsuarioRepository usuarios,
            PlatformTransactionManager transacciones) {
        this.notificaciones = notificaciones;
        this.usuarios = usuarios;
        this.nuevaTransaccion = new TransactionTemplate(transacciones);
        this.nuevaTransaccion.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void entregado(Despacho despacho) {
        // Se leen ahora, con la sesión abierta.
        String orden = despacho.getOrdenCompra().getNumeroOrdenCompra();
        Long idDespacho = despacho.getIdDespacho();
        Long idCliente = despacho.getCotizacion().getCliente().getIdCliente();
        despuesDelCommit(() -> enviar(orden, idDespacho, idCliente));
    }

    private void enviar(String orden, Long idDespacho, Long idCliente) {
        String enlace = "/despachos/" + idDespacho;
        String titulo = "Despacho entregado " + orden;

        avisarRol(RolSistema.ASISTENTE_ADMINISTRATIVO, titulo,
                "Se entregó el despacho de la orden " + orden + ". Ya puedes marcar la orden como Atendida: la factura se emite sola.", enlace);
        avisarRol(RolSistema.JEFE_ADMINISTRATIVO, titulo,
                "Se entregó el despacho de la orden " + orden + ".", enlace);
        avisarCliente(idCliente, orden);
    }

    private void despuesDelCommit(Runnable accion) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    accion.run();
                }
            });
        } else {
            accion.run();
        }
    }

    private void avisarRol(RolSistema rol, String titulo, String mensaje, String enlace) {
        try {
            nuevaTransaccion.executeWithoutResult(estado ->
                    notificaciones.avisarRol(rol, TipoAviso.DESPACHO_ENTREGADO, titulo, mensaje, enlace, false));
        } catch (RuntimeException ex) {
            log.warn("No se pudo avisar la entrega a {}: {}", rol, ex.getMessage());
        }
    }

    private void avisarCliente(Long idCliente, String orden) {
        try {
            for (Usuario usuario : usuarios.findByCliente_IdClienteAndStatus(idCliente, "A")) {
                if (usuario.getCorreo() == null || usuario.getCorreo().isBlank()) {
                    continue;
                }
                try {
                    notificaciones.enviarCorreoCliente(usuario.getCorreo(), usuario.getNombres(),
                            "Tu pedido fue entregado",
                            "El despacho de tu orden " + orden + " fue entregado. "
                                    + "Puedes ver el detalle en la sección Mis despachos del portal de GENLOGS.");
                } catch (RuntimeException ex) {
                    log.warn("No se pudo enviar el correo de entrega al cliente: {}", ex.getMessage());
                }
            }
        } catch (RuntimeException ex) {
            log.warn("No se pudo avisar la entrega al cliente: {}", ex.getMessage());
        }
    }
}
