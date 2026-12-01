package com.genlogs.app.service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.genlogs.app.dto.DecisionPortalRequest;
import com.genlogs.app.dto.PortalCotizacionResponse;
import com.genlogs.app.enums.CodigoEstadoCotizacion;
import com.genlogs.app.exception.BusinessException;
import com.genlogs.app.exception.ResourceNotFoundException;
import com.genlogs.app.model.Cotizacion;
import com.genlogs.app.model.CotizacionDetalle;
import com.genlogs.app.model.EstadoCotizacion;
import com.genlogs.app.model.OrdenCompra;
import com.genlogs.app.model.SeguimientoCotizacion;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.CotizacionDetalleRepository;
import com.genlogs.app.repository.CotizacionRepository;
import com.genlogs.app.repository.EstadoCotizacionRepository;
import com.genlogs.app.repository.OrdenCompraRepository;
import com.genlogs.app.repository.SeguimientoCotizacionRepository;
import com.genlogs.app.repository.UsuarioRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class PortalCotizacionService {

    private static final String NO_ENCONTRADA = "Cotización no encontrada";
    private static final String YA_RESUELTA = "Esta cotización ya no se puede aprobar ni rechazar";
    private static final String VENCIDA = "La cotización está vencida";
    private static final String MOTIVO_CAMBIOS = "Indica qué cambios quieres en la cotización.";
    private static final String MOTIVO_RECHAZO = "Indica por qué no aceptas la cotización.";
    private static final int MOTIVO_MIN = 10;
    private static final int MOTIVO_MAX = 300;

    private static final Set<String> OCULTAS = Set.of(
            CodigoEstadoCotizacion.BORRADOR.name(),
            CodigoEstadoCotizacion.PENDIENTE_APROBACION.name(),
            CodigoEstadoCotizacion.APROBADA_INTERNA.name());

    private final UsuarioRepository usuarioRepository;
    private final CotizacionRepository cotizacionRepository;
    private final CotizacionDetalleRepository cotizacionDetalleRepository;
    private final EstadoCotizacionRepository estadoCotizacionRepository;
    private final SeguimientoCotizacionRepository seguimientoCotizacionRepository;
    private final OrdenCompraRepository ordenCompraRepository;
    private final OrdenCompraService ordenCompraService;
    private Clock clock = Clock.system(PlazoDespacho.LIMA);

    /** Solo para pruebas. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    static LocalDate hoyLima(Clock clock) {
        return LocalDate.now(clock.withZone(PlazoDespacho.LIMA));
    }

    @Transactional(readOnly = true)
    public List<PortalCotizacionResponse> listar() {
        Long idCliente = exigirCliente().getCliente().getIdCliente();
        return cotizacionRepository.findByCliente(idCliente).stream()
                .filter(c -> !oculta(c))
                .map(c -> aRespuesta(c, false))
                .toList();
    }

    @Transactional(readOnly = true)
    public PortalCotizacionResponse detalle(Long id) {
        return aRespuesta(visible(id), true);
    }

    @Transactional
    public PortalCotizacionResponse aprobar(Long id, DecisionPortalRequest request) {
        return decidir(id, CodigoEstadoCotizacion.ACEPTADA_CLIENTE, "APROBACION_PORTAL", texto(request, "Aceptada por el cliente"));
    }

    @Transactional
    public PortalCotizacionResponse rechazar(Long id, DecisionPortalRequest request) {
        return decidirConMotivo(id, CodigoEstadoCotizacion.RECHAZADA, "RECHAZO_PORTAL",
                "Rechazada por el cliente. ", request, MOTIVO_RECHAZO);
    }

    /** El cliente pide una nueva propuesta: pasa a EN_NEGOCIACION. */
    @Transactional
    public PortalCotizacionResponse pedirCambios(Long id, DecisionPortalRequest request) {
        return decidirConMotivo(id, CodigoEstadoCotizacion.EN_NEGOCIACION, "CAMBIOS_PORTAL",
                "El cliente pidió cambios. ", request, MOTIVO_CAMBIOS);
    }

    /**
     * Tras crear la orden automática: guarda el N.º de OC del cliente si lo mandó al aprobar.
     * Si la orden aún no existe, el detalle vuelve igual; el cliente puede reintentar en /oc-cliente.
     */
    public PortalCotizacionResponse guardarNumeroOcCliente(Long id, String numero) {
        if (numero == null || numero.isBlank()) {
            return detalle(id);
        }
        try {
            return registrarOcCliente(id, numero, null);
        } catch (BusinessException e) {
            return detalle(id);
        }
    }

    /** Número y/o PDF de la OC de la minera, cuando la cotización ya está aceptada. */
    @Transactional
    public PortalCotizacionResponse registrarOcCliente(Long id, String numero, MultipartFile archivo) {
        String numeroLimpio = numero == null ? "" : numero.trim();
        boolean hayArchivo = archivo != null && !archivo.isEmpty();
        if (numeroLimpio.isEmpty() && !hayArchivo) {
            throw new BusinessException("Indica el N.º de tu orden de compra o adjunta el PDF.");
        }
        Cotizacion cotizacion = visible(id);
        String codigo = cotizacion.getEstadoCotizacion() == null
                ? null : cotizacion.getEstadoCotizacion().getCodigoEstado();
        if (!CodigoEstadoCotizacion.esAceptacionCliente(codigo)) {
            throw new BusinessException("Primero debes aceptar la cotización para registrar tu orden de compra.");
        }
        OrdenCompra orden = ordenCompraRepository
                .findFirstByCotizacion_IdCotizacionAndStatusOrderByIdOrdenCompraDesc(id, "A")
                .orElseThrow(() -> new BusinessException(
                        "Todavía estamos generando tu orden. Intenta de nuevo en un momento."));
        if (hayArchivo) {
            ordenCompraService.agregarArchivo(orden.getIdOrdenCompra(), archivo);
        }
        if (!numeroLimpio.isEmpty()) {
            aplicarNumeroOcCliente(orden.getIdOrdenCompra(), numeroLimpio);
        }
        return detalle(id);
    }

    private void aplicarNumeroOcCliente(Long idOrden, String numero) {
        OrdenCompra orden = ordenCompraRepository.findById(idOrden)
                .orElseThrow(() -> new ResourceNotFoundException("Orden no encontrada"));
        orden.setNumeroOcCliente(numero);
        Usuario usuario = exigirCliente();
        orden.setUserUpdate(usuario.getNombreUsuario());
        orden.setProcessUpdate("OC_CLIENTE_PORTAL");
        orden.setDateUpdate(LocalDateTime.now());
        ordenCompraRepository.save(orden);
    }

    private PortalCotizacionResponse decidir(Long id, CodigoEstadoCotizacion destino, String proceso, String comentario) {
        Usuario usuario = exigirCliente();
        Cotizacion cotizacion = visible(id, usuario.getCliente().getIdCliente());
        aplicarDecisionCliente(cotizacion, destino, usuario, comentario, proceso);
        return aRespuesta(cotizacion, true);
    }

    private PortalCotizacionResponse decidirConMotivo(
            Long id,
            CodigoEstadoCotizacion destino,
            String proceso,
            String prefijo,
            DecisionPortalRequest request,
            String vacio) {
        Usuario usuario = exigirCliente();
        Cotizacion cotizacion = visible(id, usuario.getCliente().getIdCliente());
        exigirDecidible(cotizacion);
        String motivo = exigirMotivo(request, vacio);
        aplicarDecisionCliente(cotizacion, destino, usuario, prefijo + motivo, proceso);
        return aRespuesta(cotizacion, true);
    }

    /**
     * El mismo cambio de estado que aprobar o rechazar en el portal:
     * solo ENVIADA o EN_NEGOCIACION, y el día de fechaValidez sigue abierto.
     */
    void aplicarDecisionCliente(
            Cotizacion cotizacion,
            CodigoEstadoCotizacion destino,
            Usuario usuario,
            String comentario,
            String proceso) {
        exigirDecidible(cotizacion);
        EstadoCotizacion estado = estadoCotizacionRepository.findByCodigoEstado(destino.name())
                .orElseThrow(() -> new BusinessException("No existe el estado " + destino.name() + " configurado"));
        cotizacion.setEstadoCotizacion(estado);
        cotizacion.setUserUpdate(usuario.getNombreUsuario());
        cotizacion.setProcessUpdate(proceso);
        cotizacion.setDateUpdate(LocalDateTime.now());
        cotizacionRepository.save(cotizacion);
        seguimiento(cotizacion, estado, usuario, comentario, proceso);
    }

    private void exigirDecidible(Cotizacion cotizacion) {
        LocalDate hoy = hoyLima(clock);
        if (puedeDecidir(cotizacion, hoy)) {
            return;
        }
        if (!fechaPermiteDecision(cotizacion, hoy)) {
            throw new BusinessException(VENCIDA);
        }
        throw new BusinessException(YA_RESUELTA);
    }

    /** ENVIADA o EN_NEGOCIACION, y fechaValidez nula o no anterior a hoy en Lima. */
    static boolean puedeDecidir(Cotizacion cotizacion) {
        return puedeDecidir(cotizacion, LocalDate.now(PlazoDespacho.LIMA));
    }

    /** fechaValidez inclusive: el día de validez se puede decidir; el siguiente, no. */
    static boolean puedeDecidir(Cotizacion cotizacion, LocalDate hoy) {
        return estadoPermiteDecision(cotizacion) && fechaPermiteDecision(cotizacion, hoy);
    }

    private static boolean estadoPermiteDecision(Cotizacion cotizacion) {
        String codigo = cotizacion.getEstadoCotizacion() == null
                ? null
                : cotizacion.getEstadoCotizacion().getCodigoEstado();
        return CodigoEstadoCotizacion.ENVIADA.name().equals(codigo)
                || CodigoEstadoCotizacion.EN_NEGOCIACION.name().equals(codigo);
    }

    private static boolean fechaPermiteDecision(Cotizacion cotizacion, LocalDate hoy) {
        LocalDate fecha = cotizacion.getFechaValidez();
        return fecha == null || !fecha.isBefore(hoy);
    }

    private Cotizacion visible(Long id) {
        return visible(id, exigirCliente().getCliente().getIdCliente());
    }

    /** Otra empresa, borrador o aprobación interna: el mismo 404, sin decir si existe. */
    private Cotizacion visible(Long id, Long idCliente) {
        Cotizacion cotizacion = cotizacionRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException(NO_ENCONTRADA));
        Long dueno = cotizacion.getCliente() != null ? cotizacion.getCliente().getIdCliente() : null;
        if (!idCliente.equals(dueno) || oculta(cotizacion) || !"A".equals(cotizacion.getStatus())) {
            throw new ResourceNotFoundException(NO_ENCONTRADA);
        }
        return cotizacion;
    }

    private static boolean oculta(Cotizacion cotizacion) {
        return cotizacion.getEstadoCotizacion() != null
                && OCULTAS.contains(cotizacion.getEstadoCotizacion().getCodigoEstado());
    }

    private Usuario exigirCliente() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
            throw new AccessDeniedException("El acceso del portal todavía no está habilitado");
        }
        Usuario usuario = usuarioRepository.findWithClienteByNombreUsuario(auth.getName()).orElse(null);
        if (usuario == null || usuario.getCliente() == null) {
            throw new AccessDeniedException("El acceso del portal todavía no está habilitado");
        }
        return usuario;
    }

    private void seguimiento(
            Cotizacion cotizacion, EstadoCotizacion estado, Usuario usuario, String comentario, String proceso) {
        SeguimientoCotizacion seguimiento = SeguimientoCotizacion.builder()
                .cotizacion(cotizacion)
                .estadoCotizacion(estado)
                .usuario(usuario)
                .fechaEvento(LocalDateTime.now())
                .comentario(comentario)
                .build();
        seguimiento.setUserCreate(usuario.getNombreUsuario());
        seguimiento.setProcessCreate(proceso);
        seguimientoCotizacionRepository.save(seguimiento);
    }

    private static String texto(DecisionPortalRequest request, String base) {
        if (request == null || request.getMotivo() == null || request.getMotivo().isBlank()) {
            return base;
        }
        return base + ". " + request.getMotivo().trim();
    }

    private static String exigirMotivo(DecisionPortalRequest request, String vacio) {
        String motivo = request == null || request.getMotivo() == null ? "" : request.getMotivo().trim();
        if (motivo.length() < MOTIVO_MIN) {
            throw new BusinessException(vacio);
        }
        if (motivo.length() > MOTIVO_MAX) {
            throw new BusinessException("El mensaje no puede pasar de " + MOTIVO_MAX + " caracteres.");
        }
        return motivo;
    }

    private PortalCotizacionResponse aRespuesta(Cotizacion cotizacion, boolean conLineas) {
        CotizacionRepository.TotalesCotizacionProjection totales = cotizacionRepository
                .findTotalesByCotizacion(cotizacion.getIdCotizacion())
                .orElse(null);
        BigDecimal subtotal = totales == null ? BigDecimal.ZERO : totales.getSubtotal();
        BigDecimal igv = totales == null ? BigDecimal.ZERO : totales.getIgv();
        BigDecimal total = totales == null ? BigDecimal.ZERO : totales.getTotal();
        PortalCotizacionResponse.PortalCotizacionResponseBuilder builder = PortalCotizacionResponse.builder()
                .id(cotizacion.getIdCotizacion())
                .codigo(cotizacion.getCodigoCotizacion())
                .fechaCotizacion(cotizacion.getFechaCotizacion())
                .fechaValidez(cotizacion.getFechaValidez())
                .estado(cotizacion.getEstadoCotizacion() != null
                        ? cotizacion.getEstadoCotizacion().getNombreEstado() : null)
                .codigoEstado(cotizacion.getEstadoCotizacion() != null
                        ? cotizacion.getEstadoCotizacion().getCodigoEstado() : null)
                .puedeDecidir(puedeDecidir(cotizacion))
                .subtotal(subtotal)
                .igv(igv)
                .total(total)
                .moneda(cotizacion.getMoneda() != null ? cotizacion.getMoneda().getCodigoMoneda() : null)
                .numeroOcCliente(numeroOc(cotizacion.getIdCotizacion()))
                .motivoAnulacion(motivoAnulacion(cotizacion));
        if (conLineas) {
            builder.ordenCompra(ordenVisible(cotizacion.getIdCotizacion()));
            builder.lineas(cotizacionDetalleRepository.findByCotizacion(cotizacion.getIdCotizacion()).stream()
                    .map(PortalCotizacionService::linea)
                    .toList());
        }
        return builder.build();
    }

    /**
     * Solo en el detalle. El listado no la consulta: sería una lectura por cotización.
     * La cotización ya pasó el filtro del cliente autenticado.
     */
    private PortalCotizacionResponse.OrdenCompraPortal ordenVisible(Long idCotizacion) {
        if (idCotizacion == null) {
            return null;
        }
        List<OrdenCompra> ordenes = ordenCompraRepository.findActivasByCotizacion(idCotizacion);
        if (ordenes == null || ordenes.isEmpty()) {
            return null;
        }
        OrdenCompra orden = ordenes.get(0);
        String numero = orden.getNumeroOrdenCompra();
        if (numero == null || numero.isBlank()) {
            return null;
        }
        return PortalCotizacionResponse.OrdenCompraPortal.builder()
                .numero(numero.trim())
                .estado(orden.getEstadoOrdenCompra() == null ? null : orden.getEstadoOrdenCompra().getNombreEstado())
                .fecha(orden.getFechaRecepcion())
                .build();
    }

    /** El comentario con el que se pasó a ANULADA. En otro estado no va. */
    private String motivoAnulacion(Cotizacion cotizacion) {
        String codigo = cotizacion.getEstadoCotizacion() == null
                ? null
                : cotizacion.getEstadoCotizacion().getCodigoEstado();
        if (!CodigoEstadoCotizacion.ANULADA.name().equals(codigo) || cotizacion.getIdCotizacion() == null) {
            return null;
        }
        return seguimientoCotizacionRepository.findByCotizacion(cotizacion.getIdCotizacion()).stream()
                .filter(s -> s.getEstadoCotizacion() != null
                        && CodigoEstadoCotizacion.ANULADA.name().equals(s.getEstadoCotizacion().getCodigoEstado()))
                .map(SeguimientoCotizacion::getComentario)
                .filter(c -> c != null && !c.isBlank())
                .findFirst()
                .orElse(null);
    }

    private String numeroOc(Long idCotizacion) {
        if (idCotizacion == null) {
            return null;
        }
        List<String> numeros = ordenCompraRepository.numerosOcCliente(idCotizacion);
        if (numeros == null || numeros.isEmpty()) {
            return null;
        }
        String numero = numeros.get(0);
        return numero == null || numero.isBlank() ? null : numero;
    }

    // Misma regla que el PDF: descripción personalizada y, si viene vacía, nombre del producto o servicio.
    private static String nombreItem(CotizacionDetalle d) {
        String personalizada = d.getDescripcionPersonalizada();
        if (personalizada != null && !personalizada.isBlank()) {
            return personalizada;
        }
        return d.getProducto() != null ? d.getProducto().getNombreProducto()
                : d.getServicio() != null ? d.getServicio().getNombreServicio() : null;
    }

    private static PortalCotizacionResponse.Linea linea(CotizacionDetalle detalle) {
        return PortalCotizacionResponse.Linea.builder()
                .descripcion(nombreItem(detalle))
                .cantidad(detalle.getCantidad())
                .unidad(detalle.getUnidadMedida() != null ? detalle.getUnidadMedida().getNombreUnidad() : null)
                .precioUnitario(detalle.getPrecioUnitario())
                .importe(detalle.getImporteLinea())
                .build();
    }
}
