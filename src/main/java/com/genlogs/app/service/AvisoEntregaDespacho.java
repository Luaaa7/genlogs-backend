package com.genlogs.app.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.genlogs.app.enums.RolSistema;
import com.genlogs.app.enums.TipoAviso;
import com.genlogs.app.model.Despacho;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.UsuarioRepository;

/**
 * Cuando un despacho pasa a ENTREGADO: aviso en la campana a la Asistente Administrativa (para que
 * la marque Atendida y se emita la factura) y al Jefe Administrativo, y un correo a los usuarios del cliente (el cliente
 * no tiene campana). Cada aviso va por separado: si uno falla, los demás salen y la entrega sigue.
 */
@Component
public class AvisoEntregaDespacho {

    private static final Logger log = LoggerFactory.getLogger(AvisoEntregaDespacho.class);

    private final NotificacionService notificaciones;
    private final UsuarioRepository usuarios;

    public AvisoEntregaDespacho(NotificacionService notificaciones, UsuarioRepository usuarios) {
        this.notificaciones = notificaciones;
        this.usuarios = usuarios;
    }

    public void entregado(Despacho despacho) {
        String orden = despacho.getOrdenCompra().getNumeroOrdenCompra();
        String enlace = "/despachos/" + despacho.getIdDespacho();
        String titulo = "Despacho entregado " + orden;

        avisarRol(RolSistema.ASISTENTE_ADMINISTRATIVO, titulo,
                "Se entregó el despacho de la orden " + orden + ". Ya puedes marcar la orden como Atendida: la factura se emite sola.", enlace);
        avisarRol(RolSistema.JEFE_ADMINISTRATIVO, titulo,
                "Se entregó el despacho de la orden " + orden + ".", enlace);
        avisarCliente(despacho, orden);
    }

    private void avisarRol(RolSistema rol, String titulo, String mensaje, String enlace) {
        try {
            notificaciones.avisarRol(rol, TipoAviso.DESPACHO_ENTREGADO, titulo, mensaje, enlace, false);
        } catch (RuntimeException ex) {
            log.warn("No se pudo avisar la entrega a {}: {}", rol, ex.getMessage());
        }
    }

    private void avisarCliente(Despacho despacho, String orden) {
        try {
            Long idCliente = despacho.getCotizacion().getCliente().getIdCliente();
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
