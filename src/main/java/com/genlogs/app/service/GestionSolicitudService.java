package com.genlogs.app.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.genlogs.app.dto.gestion.EventoSolicitudResponse;
import com.genlogs.app.dto.gestion.MarcarNoCotizableRequest;
import com.genlogs.app.dto.gestion.SolicitudInternaResponse;
import com.genlogs.app.enums.EstadoSolicitud;
import com.genlogs.app.enums.MotivoNoCotizable;
import com.genlogs.app.enums.TipoEventoSolicitud;
import com.genlogs.app.enums.TipoPlazo;
import com.genlogs.app.exception.BusinessException;
import com.genlogs.app.exception.EstadoNoPermitidoException;
import com.genlogs.app.exception.ResourceNotFoundException;
import com.genlogs.app.model.Cotizacion;
import com.genlogs.app.model.SolicitudCotizacion;
import com.genlogs.app.model.SolicitudEvento;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.CotizacionRepository;
import com.genlogs.app.repository.SolicitudCotizacionRepository;
import com.genlogs.app.repository.SolicitudEventoRepository;
import com.genlogs.app.repository.UsuarioRepository;

/**
 * BE-B · Gestión interna de la solicitud (decisión 9 de la v3.1):
 * - iniciar: PENDIENTE → EN_REVISION y se asigna a quien la toma (si nadie la tenía).
 * - pausar: EN_REVISION → EN_ESPERA_TERCERO con motivo y fecha estimada; el reloj se detiene.
 * - reanudar: vuelve a EN_REVISION y el plazo se corre lo que estuvo pausado (en tiempo hábil).
 * - reclasificar: cambia el tipo de plazo y recalcula desde la recepción. La primera vez la hace
 *   el asistente; la segunda y siguientes, solo el Jefe Administrativo.
 * - reasignar: solo el Jefe Administrativo, a otro usuario interno activo.
 * Cada cambio queda en la bitácora. Sobre COTIZADA, RECHAZADA o CANCELADA no se hace nada (409).
 */
@Service
public class GestionSolicitudService {

    private static final Logger log = LoggerFactory.getLogger(GestionSolicitudService.class);
    private static final int MENSAJE_MINIMO = 10;
    private static final int MENSAJE_MAXIMO = 500;

    private static final Set<String> FINALES = Set.of(
            EstadoSolicitud.COTIZADA.name(), EstadoSolicitud.RECHAZADA.name(), EstadoSolicitud.CANCELADA.name());
    private static final String JEFE = "ROLE_JEFE_ADMINISTRATIVO";

    private final SolicitudCotizacionRepository solicitudRepository;
    private final SolicitudEventoRepository eventoRepository;
    private final UsuarioRepository usuarioRepository;
    private final PlazoSolicitud plazo;
    private final CalendarioHabil calendario;
    private final BitacoraSolicitud bitacora;
    private final CotizacionRepository cotizacionRepository;

    /** No es final para no cambiar el constructor que arman las pruebas. Spring lo inyecta. */
    private NotificacionService notificaciones;

    public GestionSolicitudService(SolicitudCotizacionRepository solicitudRepository,
            SolicitudEventoRepository eventoRepository, UsuarioRepository usuarioRepository, PlazoSolicitud plazo,
            CalendarioHabil calendario, BitacoraSolicitud bitacora, CotizacionRepository cotizacionRepository) {
        this.solicitudRepository = solicitudRepository;
        this.eventoRepository = eventoRepository;
        this.usuarioRepository = usuarioRepository;
        this.plazo = plazo;
        this.calendario = calendario;
        this.bitacora = bitacora;
        this.cotizacionRepository = cotizacionRepository;
    }

    @Autowired
    void setNotificaciones(NotificacionService notificaciones) {
        this.notificaciones = notificaciones;
    }

    @Transactional
    public SolicitudInternaResponse iniciar(Long id) {
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(id);
        exigirEstado(s, EstadoSolicitud.PENDIENTE, "Solo se puede iniciar una solicitud pendiente");
        s.setEstadoSolicitud(EstadoSolicitud.EN_REVISION.name());
        if (s.getUsuarioAsignado() == null) {
            s.setUsuarioAsignado(yo);
        }
        guardar(s, yo, "SOLICITUD_INICIAR");
        bitacora.registrar(id, yo.getIdUsuario(), TipoEventoSolicitud.ESTADO, "PENDIENTE → EN_REVISION");
        return aRespuesta(s);
    }

    @Transactional
    public SolicitudInternaResponse pausar(Long id, String motivo, LocalDate fechaEstimada) {
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(id);
        exigirEstado(s, EstadoSolicitud.EN_REVISION, "Solo se puede pausar una solicitud en revisión");
        s.setEstadoSolicitud(EstadoSolicitud.EN_ESPERA_TERCERO.name());
        s.setPausadaDesde(LocalDateTime.now());
        s.setMotivoPausa(motivo.trim());
        s.setFechaEstimadaTercero(fechaEstimada);
        guardar(s, yo, "SOLICITUD_PAUSAR");
        bitacora.registrar(id, yo.getIdUsuario(), TipoEventoSolicitud.PAUSA,
                "Motivo: " + motivo.trim() + (fechaEstimada == null ? "" : "; fecha estimada " + fechaEstimada));
        return aRespuesta(s);
    }

    @Transactional
    public SolicitudInternaResponse reanudar(Long id) {
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(id);
        exigirEstado(s, EstadoSolicitud.EN_ESPERA_TERCERO, "La solicitud no está pausada");
        LocalDateTime ahora = LocalDateTime.now();
        long restante = calendario.minutosHabiles(s.getPausadaDesde(), s.getFechaLimiteInterna());
        LocalDateTime anterior = s.getFechaLimiteInterna();
        if (restante > 0) {
            // Si ya estaba vencida al pausar, no se le regala plazo.
            s.setFechaLimiteInterna(calendario.sumarMinutosHabiles(ahora, restante));
        }
        s.setEstadoSolicitud(EstadoSolicitud.EN_REVISION.name());
        s.setPausadaDesde(null);
        s.setMotivoPausa(null);
        s.setFechaEstimadaTercero(null);
        guardar(s, yo, "SOLICITUD_REANUDAR");
        bitacora.registrar(id, yo.getIdUsuario(), TipoEventoSolicitud.REANUDA,
                "Plazo interno: " + anterior + " → " + s.getFechaLimiteInterna());
        return aRespuesta(s);
    }

    @Transactional
    public SolicitudInternaResponse reclasificar(Long id, TipoPlazo nuevo) {
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(id);
        String anterior = s.getTipoPlazo();
        if (nuevo.name().equals(anterior)) {
            throw new BusinessException("La solicitud ya tiene el plazo " + nuevo.name());
        }
        int veces = s.getReclasificaciones() == null ? 0 : s.getReclasificaciones();
        if (veces >= 1 && !esJefe()) {
            throw new AccessDeniedException("La segunda reclasificación la hace el Jefe Administrativo");
        }
        s.setTipoPlazo(nuevo.name());
        s.setReclasificaciones((short) (veces + 1));
        s.setFechaLimiteInterna(plazo.fechaLimite(s.getDateCreate(), nuevo));
        guardar(s, yo, "SOLICITUD_RECLASIFICAR");
        bitacora.registrar(id, yo.getIdUsuario(), TipoEventoSolicitud.RECLASIFICA, anterior + " → " + nuevo.name());
        return aRespuesta(s);
    }

    /**
     * La marca como no cotizable: pasa a RECHAZADA, guarda el motivo interno y el mensaje del cliente,
     * suelta la espera de tercero y avisa por correo. COTIZADA, RECHAZADA o CANCELADA responden 409.
     */
    @Transactional
    public SolicitudInternaResponse marcarNoCotizable(Long id, MarcarNoCotizableRequest request) {
        MotivoNoCotizable motivo = MotivoNoCotizable.desde(request == null ? null : request.motivo());
        String mensaje = mensajeParaCliente(request == null ? null : request.mensajeCliente());
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(id);
        exigirAsignadoOJefe(s, yo);
        String anterior = s.getEstadoSolicitud();
        s.setEstadoSolicitud(EstadoSolicitud.RECHAZADA.name());
        s.setMotivoNoCotizable(motivo.name());
        s.setMensajeCliente(mensaje);
        s.setPausadaDesde(null);
        s.setMotivoPausa(null);
        s.setFechaEstimadaTercero(null);
        guardar(s, yo, "SOLICITUD_NO_COTIZABLE");
        bitacora.registrar(id, yo.getIdUsuario(), TipoEventoSolicitud.NO_COTIZABLE,
                anterior + " → RECHAZADA (" + motivo.name() + ")");
        avisarCliente(s, mensaje);
        return aRespuesta(s);
    }

    @Transactional
    public SolicitudInternaResponse reasignar(Long id, Long idUsuario) {
        if (!esJefe()) {
            throw new AccessDeniedException("Solo el Jefe Administrativo reasigna solicitudes");
        }
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(id);
        Usuario nuevo = usuarioRepository.findById(idUsuario)
                .filter(u -> u.getCliente() == null && u.getStatus() != null && u.getStatus().trim().equals("A")
                        && !Boolean.TRUE.equals(u.getBloqueado()))
                .orElseThrow(() -> new BusinessException("Elige un usuario interno activo"));
        String anterior = s.getUsuarioAsignado() == null ? "sin asignar" : s.getUsuarioAsignado().getNombreUsuario();
        s.setUsuarioAsignado(nuevo);
        guardar(s, yo, "SOLICITUD_REASIGNAR");
        bitacora.registrar(id, yo.getIdUsuario(), TipoEventoSolicitud.REASIGNA, anterior + " → " + nuevo.getNombreUsuario());
        return aRespuesta(s);
    }

    @Transactional(readOnly = true)
    public List<EventoSolicitudResponse> historial(Long id) {
        if (!solicitudRepository.existsById(id)) {
            throw new ResourceNotFoundException("Solicitud no encontrada");
        }
        List<SolicitudEvento> eventos = eventoRepository.findByIdSolicitudOrderByIdEventoAsc(id);
        Set<Long> ids = eventos.stream().map(SolicitudEvento::getIdUsuario)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> nombres = usuarioRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Usuario::getIdUsuario, Usuario::getNombreUsuario));
        return eventos.stream()
                .map(e -> new EventoSolicitudResponse(e.getTipoEvento(), e.getDetalle(),
                        e.getIdUsuario() == null ? null : nombres.get(e.getIdUsuario()), e.getFechaEvento()))
                .toList();
    }

    /** Detalle de una solicitud por su id (la pantalla interna ya no depende de venir desde la lista). */
    @Transactional(readOnly = true)
    public SolicitudInternaResponse detalle(Long id) {
        return aRespuesta(solicitudRepository.findById(id)
                .filter(x -> x.getStatus() != null && x.getStatus().trim().equals("A"))
                .orElseThrow(() -> new ResourceNotFoundException("Solicitud no encontrada")));
    }

    /**
     * Liga la cotización recién creada con la solicitud de la que nace. La cotización debe ser del mismo
     * cliente y la solicitud no puede tener ya otra. Si estaba pendiente, pasa a EN_REVISION con quien cotiza.
     */
    @Transactional
    public SolicitudInternaResponse vincularCotizacion(Long idSolicitud, Long idCotizacion) {
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(idSolicitud);
        Cotizacion c = cotizacionRepository.findById(idCotizacion)
                .filter(x -> x.getStatus() != null && x.getStatus().trim().equals("A"))
                .orElseThrow(() -> new ResourceNotFoundException("Cotización no encontrada"));
        if (s.getCotizacion() != null) {
            throw new BusinessException("La solicitud ya tiene la cotización " + s.getCotizacion().getCodigoCotizacion());
        }
        if (c.getCliente() == null || s.getCliente() == null
                || !s.getCliente().getIdCliente().equals(c.getCliente().getIdCliente())) {
            throw new BusinessException("La cotización debe ser del mismo cliente que la solicitud");
        }
        if (EstadoSolicitud.PENDIENTE.name().equals(s.getEstadoSolicitud())) {
            s.setEstadoSolicitud(EstadoSolicitud.EN_REVISION.name());
            if (s.getUsuarioAsignado() == null) {
                s.setUsuarioAsignado(yo);
            }
        }
        s.setCotizacion(c);
        guardar(s, yo, "SOLICITUD_VINCULAR_COTIZACION");
        bitacora.registrar(idSolicitud, yo.getIdUsuario(), TipoEventoSolicitud.ESTADO,
                "Cotización " + c.getCodigoCotizacion() + " creada desde la solicitud");
        return aRespuesta(s);
    }

    /**
     * La usa el alta de la cotización, en la misma transacción. Liga la solicitud, la pasa a COTIZADA
     * y lo anota en la bitácora. Si ya tenía cotización, responde 409 y no la cambia.
     */
    @Transactional
    public void vincularAlCrear(Long idSolicitud, Cotizacion cotizacion) {
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = abierta(idSolicitud);
        if (s.getCotizacion() != null) {
            String codigo = s.getCotizacion().getCodigoCotizacion();
            throw new EstadoNoPermitidoException(codigo == null || codigo.isBlank()
                    ? "La solicitud ya tiene una cotización"
                    : "La solicitud ya tiene la cotización " + codigo);
        }
        if (cotizacion.getCliente() == null || s.getCliente() == null
                || !s.getCliente().getIdCliente().equals(cotizacion.getCliente().getIdCliente())) {
            throw new BusinessException("La cotización debe ser del mismo cliente que la solicitud");
        }
        String anterior = s.getEstadoSolicitud();
        String codigo = cotizacion.getCodigoCotizacion() == null ? "" : cotizacion.getCodigoCotizacion();
        s.setCotizacion(cotizacion);
        s.setEstadoSolicitud(EstadoSolicitud.COTIZADA.name());
        guardar(s, yo, "SOLICITUD_COTIZADA_AL_CREAR");
        bitacora.registrar(idSolicitud, yo.getIdUsuario(), TipoEventoSolicitud.ESTADO,
                anterior + " → COTIZADA (cotización " + codigo + " creada desde la solicitud)");
    }

    /**
     * Cuando el Jefe aprueba una cotización que nació de una solicitud, la solicitud pasa a COTIZADA.
     * Si la cotización no viene de una solicitud, o ya estaba cotizada, no hace nada.
     */
    @Transactional
    public void marcarCotizadaPorCotizacion(Long idCotizacion) {
        solicitudRepository.findFirstByCotizacion_IdCotizacionAndStatus(idCotizacion, "A")
                .filter(s -> !FINALES.contains(s.getEstadoSolicitud()))
                .ifPresent(s -> {
                    Usuario yo = usuarioActual();
                    String anterior = s.getEstadoSolicitud();
                    s.setEstadoSolicitud(EstadoSolicitud.COTIZADA.name());
                    guardar(s, yo, "SOLICITUD_COTIZADA");
                    bitacora.registrar(s.getIdSolicitud(), yo.getIdUsuario(), TipoEventoSolicitud.ESTADO,
                            anterior + " → COTIZADA (cotización aprobada)");
                });
    }

    /** Vista interna de una solicitud (la usan también la lista por vencimiento y el detalle). */
    public static SolicitudInternaResponse aRespuesta(SolicitudCotizacion s) {
        Usuario a = s.getUsuarioAsignado();
        String cliente = s.getCliente() == null || s.getCliente().getTercero() == null
                ? null : s.getCliente().getTercero().getRazonSocial();
        return new SolicitudInternaResponse(s.getIdSolicitud(), s.getCodigoSolicitud(), s.getAsunto(), cliente,
                s.getEstadoSolicitud(), s.getTipoPlazo(), s.getDateCreate(), s.getFechaLimiteInterna(),
                s.getPausadaDesde(), s.getMotivoPausa(), s.getFechaEstimadaTercero(), s.getReclasificaciones(),
                a == null ? null : new SolicitudInternaResponse.UsuarioResumen(a.getIdUsuario(), a.getNombreUsuario(),
                        a.getNombres()),
                s.getCliente() == null ? null : s.getCliente().getIdCliente(),
                s.getCotizacion() == null ? null : s.getCotizacion().getIdCotizacion(),
                s.getCotizacion() == null ? null : s.getCotizacion().getCodigoCotizacion(),
                s.getMotivoNoCotizable(), s.getMensajeCliente());
    }

    // ------------------------------------------------------------------ apoyo

    private SolicitudCotizacion abierta(Long id) {
        SolicitudCotizacion s = solicitudRepository.findById(id)
                .filter(x -> x.getStatus() != null && x.getStatus().trim().equals("A"))
                .orElseThrow(() -> new ResourceNotFoundException("Solicitud no encontrada"));
        if (FINALES.contains(s.getEstadoSolicitud())) {
            throw new EstadoNoPermitidoException("La solicitud está " + s.getEstadoSolicitud().toLowerCase()
                    + " y ya no se puede cambiar");
        }
        return s;
    }

    private void exigirAsignadoOJefe(SolicitudCotizacion s, Usuario yo) {
        if (esJefe()) {
            return;
        }
        Usuario asignado = s.getUsuarioAsignado();
        if (asignado == null || asignado.getIdUsuario() == null
                || !asignado.getIdUsuario().equals(yo.getIdUsuario())) {
            throw new AccessDeniedException(
                    "Solo el asistente asignado o el Jefe Administrativo puede marcarla como no cotizable");
        }
    }

    private static String mensajeParaCliente(String texto) {
        if (texto == null || texto.isBlank()) {
            throw new BusinessException("Escribe el mensaje para el cliente");
        }
        String limpio = texto.trim();
        if (limpio.length() < MENSAJE_MINIMO || limpio.length() > MENSAJE_MAXIMO) {
            throw new BusinessException(
                    "El mensaje para el cliente debe tener entre 10 y 500 caracteres");
        }
        return limpio;
    }

    /** El cliente no tiene campanita: el aviso de un cambio de su pedido es el correo. */
    private void avisarCliente(SolicitudCotizacion s, String mensaje) {
        if (notificaciones == null || s.getCliente() == null || s.getCliente().getIdCliente() == null) {
            return;
        }
        try {
            String asunto = "Tu pedido " + s.getCodigoSolicitud() + " no se pudo cotizar";
            for (Usuario usuario : usuarioRepository.findByCliente_IdClienteAndStatus(
                    s.getCliente().getIdCliente(), "A")) {
                if (usuario.getCorreo() == null || usuario.getCorreo().isBlank()) {
                    continue;
                }
                notificaciones.enviarCorreoCliente(usuario.getCorreo(), usuario.getNombres(), asunto, mensaje);
            }
        } catch (RuntimeException ex) {
            log.warn("No se pudo avisar al cliente que la solicitud {} no se puede cotizar: {}",
                    s.getCodigoSolicitud(), ex.getMessage());
        }
    }

    private static void exigirEstado(SolicitudCotizacion s, EstadoSolicitud esperado, String mensaje) {
        if (!esperado.name().equals(s.getEstadoSolicitud())) {
            throw new EstadoNoPermitidoException(mensaje + " (está " + s.getEstadoSolicitud() + ")");
        }
    }

    private void guardar(SolicitudCotizacion s, Usuario yo, String proceso) {
        s.setUserUpdate(yo.getNombreUsuario());
        s.setProcessUpdate(proceso);
        s.setDateUpdate(LocalDateTime.now());
        solicitudRepository.save(s);
    }

    private Usuario usuarioActual() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null) {
            throw new AccessDeniedException("Sin sesión");
        }
        return usuarioRepository.findByNombreUsuario(auth.getName())
                .filter(u -> u.getCliente() == null)
                .orElseThrow(() -> new AccessDeniedException("Solo el personal interno gestiona solicitudes"));
    }

    private static boolean esJefe() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getAuthorities().stream().anyMatch(a -> JEFE.equals(a.getAuthority()));
    }
}
