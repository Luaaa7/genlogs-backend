package com.genlogs.app.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.genlogs.app.dto.AdjuntoCotizacionResponse;
import com.genlogs.app.dto.CambiarEstadoCotizacionRequest;
import com.genlogs.app.dto.CotizacionDetalleRequest;
import com.genlogs.app.dto.CotizacionDetalleResponse;
import com.genlogs.app.dto.CotizacionRequest;
import com.genlogs.app.dto.CotizacionResponse;
import com.genlogs.app.dto.EnviarCotizacionRequest;
import com.genlogs.app.dto.EnviarCotizacionResponse;
import com.genlogs.app.dto.EstadisticasCotizacionResponse;
import com.genlogs.app.dto.PaginaResponse;
import com.genlogs.app.dto.SeguimientoCotizacionResponse;
import com.genlogs.app.enums.CodigoEstadoCotizacion;
import com.genlogs.app.enums.OrigenRepuesto;
import com.genlogs.app.exception.BusinessException;
import com.genlogs.app.exception.ResourceNotFoundException;
import com.genlogs.app.model.AdjuntoCotizacion;
import com.genlogs.app.model.Cliente;
import com.genlogs.app.model.CondicionPago;
import com.genlogs.app.model.ContactoTercero;
import com.genlogs.app.model.Cotizacion;
import com.genlogs.app.model.CotizacionDetalle;
import com.genlogs.app.model.EstadoCotizacion;
import com.genlogs.app.model.Moneda;
import com.genlogs.app.model.Producto;
import com.genlogs.app.model.SectorEconomico;
import com.genlogs.app.model.SeguimientoCotizacion;
import com.genlogs.app.model.Servicio;
import com.genlogs.app.model.UnidadMedida;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.AdjuntoCotizacionRepository;
import com.genlogs.app.repository.ClienteRepository;
import com.genlogs.app.repository.CondicionPagoRepository;
import com.genlogs.app.repository.ContactoTerceroRepository;
import com.genlogs.app.repository.CotizacionDetalleRepository;
import com.genlogs.app.repository.CotizacionRepository;
import com.genlogs.app.repository.CotizacionRepository.EstadoCantidadProjection;
import com.genlogs.app.repository.CotizacionRepository.TotalesCotizacionPorIdProjection;
import com.genlogs.app.repository.CotizacionRepository.TotalesCotizacionProjection;
import com.genlogs.app.repository.EstadoCotizacionRepository;
import com.genlogs.app.repository.MonedaRepository;
import com.genlogs.app.repository.ProductoRepository;
import com.genlogs.app.repository.SectorEconomicoRepository;
import com.genlogs.app.repository.SeguimientoCotizacionRepository;
import com.genlogs.app.repository.ServicioRepository;
import com.genlogs.app.repository.UnidadMedidaRepository;
import com.genlogs.app.repository.UsuarioRepository;
import com.genlogs.app.model.Tercero;
import com.genlogs.app.model.TipoCambio;
import com.genlogs.app.repository.TipoCambioRepository;
import com.genlogs.app.service.pdf.PdfGenerationService;
import com.genlogs.app.util.PdfUtils;
import com.genlogs.app.service.pdf.PdfGenerationService.CotizacionPdfData;
import com.genlogs.app.service.pdf.PdfGenerationService.LineaPdf;

import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class CotizacionService {

    private static final Logger log =
            LoggerFactory.getLogger(CotizacionService.class);

    private static final DateTimeFormatter FMT_FECHA =
            DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /**
     * Comentarios genéricos que pueden insertar los triggers de PostgreSQL.
     * Se utilizan para evitar duplicar el historial de cotizaciones.
     */
    private static final List<String> COMENTARIOS_TRIGGER =
            List.of("Cotización registrada", "Cambio de estado");

    private final CotizacionRepository cotizacionRepository;
    private final CotizacionDetalleRepository cotizacionDetalleRepository;
    private final EstadoCotizacionRepository estadoCotizacionRepository;
    private final SeguimientoCotizacionRepository seguimientoCotizacionRepository;
    private final PdfGenerationService pdfGenerationService;
    private final AdjuntoCotizacionRepository adjuntoCotizacionRepository;
    private final ClienteRepository clienteRepository;
    private final ContactoTerceroRepository contactoTerceroRepository;
    private final UsuarioRepository usuarioRepository;
    private final MonedaRepository monedaRepository;
    private final CondicionPagoRepository condicionPagoRepository;
    private final SectorEconomicoRepository sectorEconomicoRepository;
    private final ProductoRepository productoRepository;
    private final ServicioRepository servicioRepository;
    private final UnidadMedidaRepository unidadMedidaRepository;
    private final CloudinaryService cloudinaryService;
    private final MailService mailService;
    private final TasaIgvService tasaIgvService;
    private final TipoCambioCotizacion tipoCambioCotizacion;
    private final AvisoAltoValorCotizacion avisoAltoValorCotizacion;
    private final OrdenCompraService ordenCompraService;

    /**
     * Permite controlar transacciones explícitas en operaciones que deben
     * finalizar antes de realizar llamadas HTTP externas.
     */
    private final TransactionTemplate transactionTemplate;

    /**
     * Permite configurar variables de auditoría utilizadas por los triggers
     * de PostgreSQL.
     */
    private final EntityManager entityManager;
    private final AvisoOrdenNoCreada avisoOrdenNoCreada;
    private final TipoCambioRepository tipoCambioRepository;
    private Clock clock = Clock.system(PlazoDespacho.LIMA);

    /** No es final para no cambiar el constructor que arman las pruebas. Spring lo inyecta. */
    private GestionSolicitudService gestionSolicitud;

    @Autowired
    void setGestionSolicitud(GestionSolicitudService gestionSolicitud) {
        this.gestionSolicitud = gestionSolicitud;
    }

    /** Solo para pruebas. */
    void setClock(Clock clock) {
        this.clock = clock;
    }

    private static final String MENSAJE_TIPO_CAMBIO =
            "El tipo de cambio cambió. Recalcula los importes y revísalos antes de solicitar aprobación.";

    private static final String MENSAJE_MONEDA =
            "La cotización solo admite soles o dólares.";

    static final String SOLO_BORRADOR_O_CAMBIOS =
            "Solo se actualiza una cotización en borrador o cuando el cliente quiere cambios";

    private static final String CARPETA_VERSIONES_PDF = "genlogs/cotizaciones/versiones";

    @Transactional(readOnly = true)
    public CotizacionResponse buscarPorId(Long idCotizacion) {
        return toResponseDetalle(obtenerOLanzar(idCotizacion));
    }

    @Transactional(readOnly = true)
    public CotizacionResponse buscarPorCodigo(String codigoCotizacion) {
        Cotizacion cotizacion = cotizacionRepository
                .findByCodigoCotizacion(codigoCotizacion)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Cotización no encontrada"));

        return toResponseDetalle(cotizacion);
    }

    /**
     * Listado paginado. Carga los totales de todas las cotizaciones de
     * la página en una sola consulta para evitar consultas N+1.
     */
    @Transactional(readOnly = true)
    public PaginaResponse<CotizacionResponse> listar(
            String codigoEstado,
            Long idCliente,
            String codigoMoneda,
            Pageable pageable) {

        if (codigoEstado != null && "APROBADA".equalsIgnoreCase(codigoEstado.trim())) {
            codigoEstado = CodigoEstadoCotizacion.ACEPTADA_CLIENTE.name();
        }
        Page<Cotizacion> pagina = cotizacionRepository.buscarPaginado(
                codigoEstado, idCliente, codigoMoneda, pageable);

        Map<Long, TotalesCotizacionProjection> totales =
                cargarTotales(pagina.getContent());

        return PaginaResponse.of(
                pagina.map(cotizacion -> toResponse(cotizacion, totales)));
    }

    @Transactional(readOnly = true)
    public List<CotizacionDetalleResponse> listarLineas(Long idCotizacion) {
        return cotizacionDetalleRepository.findByCotizacion(idCotizacion)
                .stream()
                .map(this::toLineaResponse)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<SeguimientoCotizacionResponse> listarSeguimiento(
            Long idCotizacion) {

        return mapearSeguimientos(
                seguimientoCotizacionRepository.findByCotizacion(idCotizacion));
    }

    @Transactional(readOnly = true)
    public List<AdjuntoCotizacionResponse> listarAdjuntos(Long idCotizacion) {
        return adjuntoCotizacionRepository.findByCotizacion(idCotizacion)
                .stream()
                .map(this::toAdjuntoResponse)
                .toList();
    }

    @Transactional
    public CotizacionResponse crear(CotizacionRequest request) {
        Long idCliente = resolverIdCliente(request);
        Integer idMoneda = resolverIdMoneda(request);
        Integer idCondicionPago = resolverIdCondicionPago(request);
        List<CotizacionDetalleRequest> lineas = resolverLineas(request);
        // El costo y el margen llegan calculados: se validan y se guardan, no se recalculan.
        exigirImportes(lineas);

        Cliente cliente = clienteRepository.findById(idCliente)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Cliente no encontrado"));

        ContactoTercero contacto = resolverContacto(cliente, request.getIdContacto());

        Moneda moneda = monedaRepository.findById(idMoneda)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Moneda no encontrada"));
        exigirMonedaCotizacion(moneda);

        CondicionPago condicionPago = condicionPagoRepository
                .findById(idCondicionPago)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Condición de pago no encontrada"));

        SectorEconomico sector = request.getIdSectorEconomico() != null
                ? sectorEconomicoRepository
                        .findById(request.getIdSectorEconomico())
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Sector económico no encontrado"))
                : cliente.getSectorEconomico();

        EstadoCotizacion estadoBorrador = estadoCotizacionRepository
                .findByCodigoEstado("BORRADOR")
                .orElseThrow(() ->
                        new BusinessException(
                                "No existe el estado BORRADOR configurado"));

        Usuario vendedor = usuarioActual();
        LocalDate hoy = LocalDate.now(clock.withZone(PlazoDespacho.LIMA));

        Cotizacion cotizacion = Cotizacion.builder()
                .cliente(cliente)
                .contacto(contacto)
                .usuarioVendedor(vendedor)
                .estadoCotizacion(estadoBorrador)
                .moneda(moneda)
                .condicionPago(condicionPago)
                .sectorEconomico(sector)
                .fechaCotizacion(hoy)
                .fechaValidez(hoy.plusDays(15))
                .observaciones(request.getObservaciones())
                // La tasa que rige hoy queda guardada en la cotización.
                .porcentajeIgv(tasaIgvService.porcentajeVigente(hoy))
                // Propuesta C1: se valida el cambio propuesto. La cotización aún no existe,
                // así que no hay un tipoCambioUsado previo que reutilizar.
                .tipoCambioUsado(tipoCambioAlCrear(moneda, request))
                .build();

        cotizacion.setUserCreate(vendedor.getNombreUsuario());
        cotizacion.setProcessCreate("ALTA_COTIZACION");

        // El código de cotización lo genera el trigger de la base de datos.
        cotizacion = cotizacionRepository.save(cotizacion);

        for (CotizacionDetalleRequest lineaRequest : lineas) {
            CotizacionDetalle linea = construirLinea(
                    cotizacion, lineaRequest, vendedor.getNombreUsuario());

            cotizacionDetalleRepository.save(linea);
        }

        cotizacionDetalleRepository.flush();

        String codigoGenerado = resolverCodigoCotizacion(cotizacion);
        if (request.getIdSolicitud() != null) {
            cotizacion.setCodigoCotizacion(codigoGenerado);
            gestionSolicitud.vincularAlCrear(request.getIdSolicitud(), cotizacion);
        }

        SeguimientoCotizacion creada = registrarSeguimiento(
                cotizacion, estadoBorrador, vendedor, "Cotización creada");
        archivarPdfActual(cotizacion, creada);

        return toResponseDetalle(cotizacion, codigoGenerado);
    }

    /**
     * Actualiza la misma cotización tras una devolución. No crea otra fila
     * ni otro código. El tipoCambioUsado guardado se conserva (propuesta C1).
     */
    @Transactional
    public CotizacionResponse actualizar(Long idCotizacion, CotizacionRequest request) {
        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);
        if (!puedeEditar(cotizacion)) {
            throw new BusinessException(SOLO_BORRADOR_O_CAMBIOS);
        }
        boolean porCambiosDelCliente = CodigoEstadoCotizacion.EN_NEGOCIACION.name()
                .equalsIgnoreCase(cotizacion.getEstadoCotizacion().getCodigoEstado());

        Long idCliente = resolverIdCliente(request);
        Integer idMoneda = resolverIdMoneda(request);
        Integer idCondicionPago = resolverIdCondicionPago(request);
        List<CotizacionDetalleRequest> lineas = resolverLineas(request);
        exigirImportes(lineas);

        Cliente cliente = clienteRepository.findById(idCliente)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente no encontrado"));
        ContactoTercero contacto = resolverContacto(cliente, request.getIdContacto());

        Moneda moneda = monedaRepository.findById(idMoneda)
                .orElseThrow(() -> new ResourceNotFoundException("Moneda no encontrada"));
        exigirMonedaCotizacion(moneda);
        CondicionPago condicionPago = condicionPagoRepository.findById(idCondicionPago)
                .orElseThrow(() -> new ResourceNotFoundException("Condición de pago no encontrada"));
        SectorEconomico sector = request.getIdSectorEconomico() != null
                ? sectorEconomicoRepository.findById(request.getIdSectorEconomico())
                        .orElseThrow(() -> new ResourceNotFoundException("Sector económico no encontrado"))
                : cliente.getSectorEconomico();

        conservarTipoCambio(cotizacion, moneda, request);
        Usuario usuario = usuarioActual();
        if (porCambiosDelCliente) {
            cotizacion.setEstadoCotizacion(estadoDe(CodigoEstadoCotizacion.PENDIENTE_APROBACION));
        }
        cotizacion.setCliente(cliente);
        cotizacion.setContacto(contacto);
        cotizacion.setMoneda(moneda);
        cotizacion.setCondicionPago(condicionPago);
        cotizacion.setSectorEconomico(sector);
        cotizacion.setObservaciones(request.getObservaciones());
        cotizacion.setUserUpdate(usuario.getNombreUsuario());
        cotizacion.setProcessUpdate("ACTUALIZAR_COTIZACION");
        cotizacion.setDateUpdate(LocalDateTime.now());
        cotizacionRepository.save(cotizacion);

        reemplazarLineas(cotizacion, lineas, usuario.getNombreUsuario());
        String comentario = porCambiosDelCliente
                ? "Cotización actualizada tras la solicitud de cambios"
                : "Cotización actualizada tras devolución";
        SeguimientoCotizacion guardada = registrarSeguimiento(
                cotizacion, cotizacion.getEstadoCotizacion(), usuario, comentario);
        archivarPdfActual(cotizacion, guardada);
        return toResponseDetalle(cotizacion);
    }

    @Transactional
    public CotizacionResponse cambiarEstado(
            Long idCotizacion,
            CambiarEstadoCotizacionRequest request) {

        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);

        String codigoEstado = request.codigoEstadoResuelto();

        if (codigoEstado == null || codigoEstado.isBlank()) {
            throw new BusinessException(
                    "Debe indicar el código del nuevo estado");
        }

        ReglasAprobacionCotizacion.validarCambioLibre(
                cotizacion.getEstadoCotizacion().getCodigoEstado(),
                codigoEstado,
                request.comentarioResuelto());

        EstadoCotizacion nuevoEstado = buscarEstado(codigoEstado);

        if (Boolean.TRUE.equals(
                cotizacion.getEstadoCotizacion().getEsFinal())) {
            throw new BusinessException(
                    "No se puede cambiar el estado de una cotización ya finalizada");
        }

        cotizacion.setEstadoCotizacion(nuevoEstado);

        Usuario usuario = usuarioActual();

        cotizacion.setUserUpdate(usuario.getNombreUsuario());
        cotizacion.setProcessUpdate("CAMBIO_ESTADO_COTIZACION");
        cotizacion.setDateUpdate(LocalDateTime.now());

        cotizacion = cotizacionRepository.save(cotizacion);

        registrarSeguimiento(
                cotizacion, nuevoEstado, usuario, request.comentarioResuelto());

        return toResponseDetalle(cotizacion);
    }

    /**
     * La llama el controlador cuando la aprobación ya se confirmó.
     * No abre esa transacción: si la orden falla, la cotización sigue APROBADA.
     */
    public void registrarOrdenSiAprobada(Long idCotizacion, String codigoEstado) {
        if (!CodigoEstadoCotizacion.esAceptacionCliente(codigoEstado)) {
            return;
        }
        try {
            ordenCompraService.crearAutomatica(idCotizacion);
        } catch (RuntimeException e) {
            log.warn("No se pudo registrar sola la orden de la cotización {}: {}", idCotizacion, e.getMessage());
            try {
                avisoOrdenNoCreada.avisar(idCotizacion);
            } catch (RuntimeException aviso) {
                log.error("No se pudo avisar que la orden de la cotización " + idCotizacion + " no se creó", aviso);
            }
            try {
                avisoOrdenNoCreada.registrarSeguimiento(idCotizacion, e.getMessage());
            } catch (RuntimeException seguimiento) {
                log.error("No se pudo dejar el seguimiento del fallo de la orden " + idCotizacion, seguimiento);
            }
        }
    }

    @Transactional
    public CotizacionResponse solicitarAprobacion(Long idCotizacion) {
        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);
        ReglasAprobacionCotizacion.exigir(
                cotizacion.getEstadoCotizacion().getCodigoEstado(),
                CodigoEstadoCotizacion.BORRADOR,
                ReglasAprobacionCotizacion.SOLO_BORRADOR);
        return mover(cotizacion, CodigoEstadoCotizacion.PENDIENTE_APROBACION,
                "SOLICITAR_APROBACION", "Enviada a aprobación del Jefe");
    }

    @Transactional
    public CotizacionResponse aprobar(Long idCotizacion) {
        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);
        ReglasAprobacionCotizacion.exigir(
                cotizacion.getEstadoCotizacion().getCodigoEstado(),
                CodigoEstadoCotizacion.PENDIENTE_APROBACION,
                ReglasAprobacionCotizacion.SOLO_PENDIENTE);
        Usuario usuario = usuarioActual();
        EstadoCotizacion destino = estadoDe(CodigoEstadoCotizacion.APROBADA_INTERNA);
        aplicarEstado(cotizacion, destino, usuario, "APROBAR_COTIZACION");
        BigDecimal total = cotizacionRepository.findTotalesByCotizacion(idCotizacion)
                .map(TotalesCotizacionProjection::getTotal)
                .orElse(BigDecimal.ZERO);
        avisoAltoValorCotizacion.alAprobar(cotizacion, total);
        cotizacionRepository.save(cotizacion);
        registrarSeguimiento(cotizacion, destino, usuario,
                "Aprobada por " + usuario.getNombreUsuario());
        return toResponseDetalle(cotizacion);
    }

    @Transactional
    public CotizacionResponse devolver(Long idCotizacion, String motivo) {
        ReglasAprobacionCotizacion.exigirMotivo(motivo);
        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);
        ReglasAprobacionCotizacion.exigir(
                cotizacion.getEstadoCotizacion().getCodigoEstado(),
                CodigoEstadoCotizacion.PENDIENTE_APROBACION,
                ReglasAprobacionCotizacion.SOLO_PENDIENTE);
        return mover(cotizacion, CodigoEstadoCotizacion.BORRADOR,
                "DEVOLVER_COTIZACION", motivo.trim());
    }

    @Transactional
    public AdjuntoCotizacionResponse agregarAdjunto(
            Long idCotizacion,
            MultipartFile archivo) {

        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);

        String url = cloudinaryService.subirDocumento(
                archivo, "genlogs/cotizaciones/adjuntos");

        AdjuntoCotizacion adjunto = AdjuntoCotizacion.builder()
                .cotizacion(cotizacion)
                .nombreArchivo(archivo.getOriginalFilename())
                .urlArchivo(url)
                .build();

        adjunto.setUserCreate(usuarioActual().getNombreUsuario());
        adjunto.setProcessCreate("ALTA_ADJUNTO_COTIZACION");

        adjunto = adjuntoCotizacionRepository.save(adjunto);

        return AdjuntoCotizacionResponse.builder()
                .idAdjunto(adjunto.getIdAdjunto())
                .id(adjunto.getIdAdjunto())
                .nombreArchivo(adjunto.getNombreArchivo())
                .urlArchivo(adjunto.getUrlArchivo())
                .urlCloudinary(adjunto.getUrlArchivo())
                .tipoArchivo(extensionDe(adjunto.getNombreArchivo()))
                .tamanio(archivo.getSize())
                .fechaSubida(fechaSubida(adjunto.getDateCreate()))
                .subidoPor(adjunto.getUserCreate())
                .build();
    }

    @Transactional
    public void eliminarAdjunto(Long idCotizacion, Long idAdjunto) {
        AdjuntoCotizacion adjunto = adjuntoCotizacionRepository
                .findById(idAdjunto)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Adjunto no encontrado"));

        if (!adjunto.getCotizacion().getIdCotizacion().equals(idCotizacion)) {
            throw new BusinessException(
                    "El adjunto no pertenece a la cotización indicada");
        }

        cloudinaryService.eliminarPorUrl(
                adjunto.getUrlArchivo(), CloudinaryService.TIPO_DOCUMENTO);

        adjunto.setStatus("I");
        adjunto.setUserUpdate(usuarioActual().getNombreUsuario());
        adjunto.setProcessUpdate("BAJA_ADJUNTO_COTIZACION");
        adjunto.setDateUpdate(LocalDateTime.now());

        adjuntoCotizacionRepository.save(adjunto);
    }

    @Transactional
    public void eliminarAdjunto(Long idAdjunto) {
        AdjuntoCotizacion adjunto = adjuntoCotizacionRepository
                .findById(idAdjunto)
                .orElseThrow(() ->
                        new ResourceNotFoundException("Adjunto no encontrado"));

        eliminarAdjunto(
                adjunto.getCotizacion().getIdCotizacion(), idAdjunto);
    }

    /**
     * Prepara los datos dentro de una transacción, envía el correo fuera
     * de ella y abre otra transacción para actualizar el estado.
     */
    public EnviarCotizacionResponse enviar(
            Long idCotizacion,
            EnviarCotizacionRequest request) {

        if (request == null
                || request.getCorreoDestinatario() == null
                || request.getCorreoDestinatario().isBlank()) {

            return EnviarCotizacionResponse.builder()
                    .success(false)
                    .mensaje("El correo destinatario es obligatorio.")
                    .build();
        }

        DatosEnvio datos = transactionTemplate.execute(status -> {
            Cotizacion cotizacion = obtenerOLanzar(idCotizacion);
            ReglasAprobacionCotizacion.exigir(
                    cotizacion.getEstadoCotizacion().getCodigoEstado(),
                    CodigoEstadoCotizacion.APROBADA_INTERNA,
                    ReglasAprobacionCotizacion.SOLO_APROBADA_INTERNA);

            return new DatosEnvio(
                    obtenerNombreCliente(cotizacion),
                    construirCuerpoCorreo(cotizacion, request, false),
                    construirCuerpoCorreo(cotizacion, request, true),
                    usuarioActual(),
                    nombreArchivoPdf(cotizacion),
                    descargarPdf(idCotizacion));
        });

        if (datos == null) {
            return EnviarCotizacionResponse.builder()
                    .success(false)
                    .mensaje(
                            "No se pudo procesar la cotización. Intenta de nuevo.")
                    .build();
        }

        String destinatarioLimpio =
                request.getCorreoDestinatario().trim();

        // El PDF de la cotización va adjunto, igual que el que se descarga.
        boolean enviado = mailService.enviarCorreo(
                destinatarioLimpio,
                datos.nombreCliente(),
                request.getAsunto(),
                datos.cuerpoHtml(),
                datos.cuerpoTexto(),
                datos.nombrePdf(),
                datos.pdf());

        if (enviado) {
            Usuario usuario = datos.usuario();

            transactionTemplate.executeWithoutResult(status ->
                    marcarComoEnviadaSiBorrador(
                            idCotizacion, usuario, destinatarioLimpio, datos.pdf()));
        }

        return EnviarCotizacionResponse.builder()
                .success(enviado)
                .mensaje(enviado
                        ? "Cotización enviada a " + destinatarioLimpio
                        : "No se pudo enviar el correo. Intenta de nuevo o revisa la configuración de correo.")
                .build();
    }

    /**
     * Pasa APROBADA_INTERNA a ENVIADA. Se invoca dentro del TransactionTemplate,
     * después de que el correo al cliente salió bien.
     */
    public void marcarComoEnviadaSiBorrador(
            Long idCotizacion,
            Usuario usuario,
            String destinatario) {
        marcarComoEnviadaSiBorrador(idCotizacion, usuario, destinatario, null);
    }

    public void marcarComoEnviadaSiBorrador(
            Long idCotizacion,
            Usuario usuario,
            String destinatario,
            byte[] pdfEnviado) {

        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);
        ReglasAprobacionCotizacion.exigir(
                cotizacion.getEstadoCotizacion().getCodigoEstado(),
                CodigoEstadoCotizacion.APROBADA_INTERNA,
                ReglasAprobacionCotizacion.SOLO_APROBADA_INTERNA);
        EstadoCotizacion enviada = estadoDe(CodigoEstadoCotizacion.ENVIADA);
        aplicarEstado(cotizacion, enviada, usuario, "ENVIO_COTIZACION");
        if (cotizacion.getFechaEnvio() == null) {
            cotizacion.setFechaEnvio(LocalDateTime.now());
        }
        cotizacionRepository.save(cotizacion);
        SeguimientoCotizacion enviadaFila = registrarSeguimiento(
                cotizacion, enviada, usuario, "Cotización enviada a " + destinatario);
        if (pdfEnviado != null) {
            archivarPdfEntregado(cotizacion, enviadaFila, pdfEnviado);
        }
    }

    @Transactional(readOnly = true)
    public byte[] descargarPdf(Long idCotizacion) {
        Cotizacion cotizacion = obtenerOLanzar(idCotizacion);

        List<CotizacionDetalle> lineas =
                cotizacionDetalleRepository.findByCotizacion(idCotizacion);

        TotalesCotizacionProjection totales = cotizacionRepository
                .findTotalesByCotizacion(idCotizacion)
                .orElse(null);

        String moneda = PdfUtils.simboloMoneda(cotizacion.getMoneda());

        // Cada línea con su detalle (marca, descripción, código) como en las cotizaciones de GENLOGS.
        List<LineaPdf> filas = new ArrayList<>();
        for (CotizacionDetalle detalle : lineas) {
            filas.add(PdfGenerationService.linea(
                    detalle.getProducto(),
                    detalle.getServicio(),
                    detalle.getUnidadMedida(),
                    detalle.getDescripcionPersonalizada(),
                    detalle.getCantidad(),
                    detalle.getPrecioUnitario(),
                    detalle.getDescuentoUnitario(),
                    detalle.getImporteLinea() != null
                            ? detalle.getImporteLinea()
                            : calcularImporteLinea(detalle),
                    moneda));
        }

        Tercero tercero = cotizacion.getCliente() != null
                ? cotizacion.getCliente().getTercero()
                : null;
        Usuario vendedor = cotizacion.getUsuarioVendedor();

        CotizacionPdfData data = new CotizacionPdfData(
                cotizacion.getCodigoCotizacion() != null
                        ? cotizacion.getCodigoCotizacion()
                        : "Borrador",
                cotizacion.getFechaCotizacion(),
                cotizacion.getFechaValidez(),
                obtenerNombreCliente(cotizacion),
                PdfUtils.documentoTercero(tercero),
                PdfUtils.direccionTercero(tercero),
                cotizacion.getContacto() != null
                        ? cotizacion.getContacto().getNombres()
                        : null,
                cotizacion.getCondicionPago() != null
                        ? cotizacion.getCondicionPago().getNombreCondicion()
                        : null,
                moneda,
                PdfUtils.nombreMoneda(cotizacion.getMoneda()),
                filas,
                totales != null && totales.getSubtotal() != null
                        ? totales.getSubtotal()
                        : BigDecimal.ZERO,
                totales != null && totales.getIgv() != null
                        ? totales.getIgv()
                        : BigDecimal.ZERO,
                totales != null && totales.getTotal() != null
                        ? totales.getTotal()
                        : BigDecimal.ZERO,
                cotizacion.getPorcentajeIgv(),
                cotizacion.getObservaciones(),
                vendedor != null ? vendedor.getNombres() : null,
                vendedor != null ? vendedor.getCorreo() : null
        );

        return pdfGenerationService.generarPdfCotizacion(data);
    }

    @Transactional
    public CotizacionResponse duplicar(Long idCotizacion) {
        Cotizacion original = obtenerOLanzar(idCotizacion);
        exigirMonedaCotizacion(original.getMoneda());

        EstadoCotizacion estadoBorrador = estadoCotizacionRepository
                .findByCodigoEstado("BORRADOR")
                .orElseThrow(() ->
                        new BusinessException(
                                "No existe el estado BORRADOR configurado"));

        Usuario usuario = usuarioActual();
        LocalDate hoy = LocalDate.now(clock.withZone(PlazoDespacho.LIMA));

        Cotizacion copia = Cotizacion.builder()
                .cliente(original.getCliente())
                .contacto(original.getContacto())
                .usuarioVendedor(usuario)
                .estadoCotizacion(estadoBorrador)
                .moneda(original.getMoneda())
                .condicionPago(original.getCondicionPago())
                .sectorEconomico(original.getSectorEconomico())
                .fechaCotizacion(hoy)
                .fechaValidez(hoy.plusDays(15))
                .observaciones(original.getObservaciones())
                // La copia es un documento nuevo: usa la tasa que rige hoy.
                .porcentajeIgv(tasaIgvService.porcentajeVigente(hoy))
                .tipoCambioUsado(tipoCambioCotizacion.vigente())
                .build();

        copia.setUserCreate(usuario.getNombreUsuario());
        copia.setProcessCreate("DUPLICAR_COTIZACION");

        copia = cotizacionRepository.save(copia);

        for (CotizacionDetalle lineaOriginal :
                cotizacionDetalleRepository.findByCotizacion(idCotizacion)) {

            CotizacionDetalle lineaCopia = CotizacionDetalle.builder()
                    .cotizacion(copia)
                    .producto(lineaOriginal.getProducto())
                    .servicio(lineaOriginal.getServicio())
                    .unidadMedida(lineaOriginal.getUnidadMedida())
                    .descripcionPersonalizada(
                            lineaOriginal.getDescripcionPersonalizada())
                    .cantidad(lineaOriginal.getCantidad())
                    .precioUnitario(lineaOriginal.getPrecioUnitario())
                    .costoUnitario(lineaOriginal.getCostoUnitario())
                    .margenPorcentaje(lineaOriginal.getMargenPorcentaje())
                    .descuentoUnitario(lineaOriginal.getDescuentoUnitario())
                    .origen(lineaOriginal.getOrigen())
                    .idSourcing(lineaOriginal.getIdSourcing())
                    .build();

            lineaCopia.setUserCreate(usuario.getNombreUsuario());
            lineaCopia.setProcessCreate("DUPLICAR_LINEA_COTIZACION");

            cotizacionDetalleRepository.save(lineaCopia);
        }

        cotizacionDetalleRepository.flush();

        String codigoGenerado = resolverCodigoCotizacion(copia);

        registrarSeguimiento(
                copia,
                estadoBorrador,
                usuario,
                "Duplicada desde " + original.getCodigoCotizacion());

        return toResponseDetalle(copia, codigoGenerado);
    }

    @Transactional(readOnly = true)
    public EstadisticasCotizacionResponse obtenerEstadisticas() {
        List<EstadoCantidadProjection> agrupado =
                cotizacionRepository.countAgrupadoPorEstado();

        Map<String, Long> totalPorEstado = new LinkedHashMap<>();
        long total = 0;

        for (EstadoCantidadProjection proyeccion : agrupado) {
            totalPorEstado.put(
                    proyeccion.getEstado(), proyeccion.getCantidad());

            total += proyeccion.getCantidad();
        }

        long aprobadas = cotizacionRepository.countAprobadas();

        BigDecimal montoPendiente =
                cotizacionRepository.sumTotalPendiente();

        // Por moneda: no se suman dólares con soles (bug #3).
        Map<String, BigDecimal> pendientePorMoneda = new LinkedHashMap<>();
        for (CotizacionRepository.MonedaMontoProjection fila
                : cotizacionRepository.sumTotalPendientePorMoneda()) {
            if (fila.getMoneda() != null) {
                pendientePorMoneda.put(
                        fila.getMoneda().trim(),
                        fila.getMonto() != null ? fila.getMonto() : BigDecimal.ZERO);
            }
        }

        double tasaAprobacion = total > 0
                ? BigDecimal.valueOf(aprobadas * 100.0 / total)
                        .setScale(2, RoundingMode.HALF_UP)
                        .doubleValue()
                : 0.0;

        return EstadisticasCotizacionResponse.builder()
                .totalCotizaciones(total)
                .totalPorEstado(totalPorEstado)
                .montoTotalPendiente(
                        montoPendiente != null
                                ? montoPendiente
                                : BigDecimal.ZERO)
                .montoPendientePorMoneda(pendientePorMoneda)
                .tasaAprobacion(tasaAprobacion)
                .build();
    }

    // ------------------------------------------------------------
    // Construcción de líneas y resolución de unidades de medida
    // ------------------------------------------------------------

    CotizacionDetalle construirLinea(
            Cotizacion cotizacion,
            CotizacionDetalleRequest req,
            String usuario) {

        String descripcion = descripcionDeLinea(req);

        boolean sinCatalogo =
                req.getIdProducto() == null && req.getIdServicio() == null;

        if (!sinCatalogo
                && (req.getIdProducto() == null)
                        == (req.getIdServicio() == null)) {

            throw new BusinessException(
                    "Cada línea debe tener producto O servicio, no ambos ni ninguno");
        }

        if (sinCatalogo
                && (descripcion == null || descripcion.isBlank())) {

            throw new BusinessException(
                    "Cada línea debe tener producto O servicio, o una descripción");
        }

        Producto producto = null;
        Servicio servicio = null;

        if (req.getIdProducto() != null) {
            producto = productoRepository.findById(req.getIdProducto())
                    .orElseThrow(() ->
                            new ResourceNotFoundException(
                                    "Producto no encontrado"));
        } else if (req.getIdServicio() != null) {
            servicio = servicioRepository.findById(req.getIdServicio())
                    .orElseThrow(() ->
                            new ResourceNotFoundException(
                                    "Servicio no encontrado"));
        }

        UnidadMedida unidad = resolverUnidadMedida(req, producto);

        CotizacionDetalle linea = CotizacionDetalle.builder()
                .cotizacion(cotizacion)
                .producto(producto)
                .servicio(servicio)
                .unidadMedida(unidad)
                .descripcionPersonalizada(descripcion)
                .cantidad(req.getCantidad())
                .precioUnitario(req.getPrecioUnitario())
                .costoUnitario(req.getCostoUnitario())
                .margenPorcentaje(req.getMargenPorcentaje())
                .descuentoUnitario(
                        req.getDescuentoUnitario() != null
                                ? req.getDescuentoUnitario()
                                : BigDecimal.ZERO)
                .build();

        aplicarOrigen(linea, req, false);
        if (req.getIdSourcing() != null) {
            com.genlogs.app.sourcing.HistorialSourcing ref = entityManager.find(
                    com.genlogs.app.sourcing.HistorialSourcing.class, req.getIdSourcing());
            if (ref == null) {
                throw new ResourceNotFoundException("No existe la referencia " + req.getIdSourcing());
            }
            linea.setIdSourcing(req.getIdSourcing());
            if (linea.getCostoUnitario() == null && ref.getCostoPuestoLima() != null) {
                linea.setCostoUnitario(ref.getCostoPuestoLima());
            }
            if (linea.getOrigen() == null) {
                OrigenRepuesto delSourcing = codigoOrigen(ref.getOrigen());
                if (delSourcing != null) {
                    linea.setOrigen(delSourcing);
                }
            }
        }
        linea.setUserCreate(usuario);
        linea.setProcessCreate("ALTA_LINEA_COTIZACION");

        return linea;
    }

    /**
     * Alta: el request manda; si no viene y hay producto, se copia producto.origen
     * en ese momento; sin producto queda nulo.
     * Edición: un origen ya guardado solo cambia cuando el request trae otro.
     * Hoy no hay endpoint que edite líneas; la regla queda para no pisarlo.
     */
    void aplicarOrigen(CotizacionDetalle linea, CotizacionDetalleRequest req, boolean edicion) {
        if (req.getOrigen() != null) {
            linea.setOrigen(req.getOrigen());
            return;
        }
        if (edicion) {
            return;
        }
        Long idProducto = linea.getProducto() == null ? null : linea.getProducto().getIdProducto();
        if (idProducto == null) {
            linea.setOrigen(null);
            return;
        }
        linea.setOrigen(origenDeProducto(idProducto));
    }

    private OrigenRepuesto origenDeProducto(Long idProducto) {
        List<String> leidos = productoRepository.findOrigenById(idProducto);
        if (leidos == null || leidos.isEmpty()) {
            return null;
        }
        return codigoOrigen(leidos.get(0));
    }

    private static OrigenRepuesto codigoOrigen(String crudo) {
        if (crudo == null || crudo.isBlank()) {
            return null;
        }
        try {
            return OrigenRepuesto.valueOf(crudo.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    private UnidadMedida resolverUnidadMedida(
            CotizacionDetalleRequest req,
            Producto producto) {

        if (req.getIdUnidadMedida() != null) {
            return unidadMedidaRepository.findById(req.getIdUnidadMedida())
                    .orElseThrow(() ->
                            new ResourceNotFoundException(
                                    "Unidad de medida no encontrada"));
        }

        if (producto != null && producto.getUnidadMedida() != null) {
            return producto.getUnidadMedida();
        }

        return unidadMedidaRepository
                .findFirstByStatusOrderByIdUnidadMedidaAsc("A")
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "No hay unidades de medida activas configuradas"));
    }

    private String descripcionDeLinea(CotizacionDetalleRequest req) {
        if (req.getDescripcionPersonalizada() != null
                && !req.getDescripcionPersonalizada().isBlank()) {
            return req.getDescripcionPersonalizada();
        }

        if (req.getDescripcion() != null
                && !req.getDescripcion().isBlank()) {
            return req.getDescripcion();
        }

        if (req.getProducto() != null
                && !req.getProducto().isBlank()) {
            return req.getProducto();
        }

        if (req.getServicio() != null
                && !req.getServicio().isBlank()) {
            return req.getServicio();
        }

        return null;
    }

    // ------------------------------------------------------------
    // Seguimiento y auditoría
    // ------------------------------------------------------------

    private SeguimientoCotizacion registrarSeguimiento(
            Cotizacion cotizacion,
            EstadoCotizacion estado,
            Usuario usuario,
            String comentario) {

        cotizacionRepository.flush();

        SeguimientoCotizacion delTrigger =
                seguimientoCotizacionRepository
                        .findByCotizacion(cotizacion.getIdCotizacion())
                        .stream()
                        .filter(s -> s.getEstadoCotizacion()
                                .getIdEstadoCotizacion()
                                .equals(estado.getIdEstadoCotizacion()))
                        .filter(s -> COMENTARIOS_TRIGGER
                                .contains(s.getComentario()))
                        .max((x, y) -> Long.compare(
                                x.getIdSeguimiento(), y.getIdSeguimiento()))
                        .orElse(null);

        if (delTrigger != null) {
            if (comentario != null && !comentario.isBlank()) {
                delTrigger.setComentario(comentario);
                return seguimientoCotizacionRepository.save(delTrigger);
            }

            return delTrigger;
        }

        return insertarSeguimiento(cotizacion, estado, usuario, comentario);
    }

    private SeguimientoCotizacion insertarSeguimiento(
            Cotizacion cotizacion,
            EstadoCotizacion estado,
            Usuario usuario,
            String comentario) {

        SeguimientoCotizacion seguimiento = SeguimientoCotizacion.builder()
                .cotizacion(cotizacion)
                .estadoCotizacion(estado)
                .usuario(usuario)
                .fechaEvento(LocalDateTime.now())
                .comentario(comentario)
                .build();

        seguimiento.setUserCreate(usuario.getNombreUsuario());
        seguimiento.setProcessCreate("SEGUIMIENTO_COTIZACION");

        return seguimientoCotizacionRepository.save(seguimiento);
    }

    /**
     * Arma el PDF de las líneas actuales y deja la URL en la fila, si todavía
     * no tiene una. Un fallo de Cloudinary o del PDF no deshace el guardado.
     */
    private void archivarPdfActual(Cotizacion cotizacion, SeguimientoCotizacion fila) {
        if (versionYaArchivada(fila)) {
            return;
        }
        try {
            archivarPdfEntregado(cotizacion, fila, descargarPdf(cotizacion.getIdCotizacion()));
        } catch (RuntimeException e) {
            log.error("No se pudo guardar el PDF de la versión de la cotización {}",
                    cotizacion.getIdCotizacion(), e);
        }
    }

    /** Sube el mismo PDF que ya se adjuntó al correo. No arma otro. */
    private void archivarPdfEntregado(Cotizacion cotizacion, SeguimientoCotizacion fila, byte[] pdf) {
        if (versionYaArchivada(fila)) {
            return;
        }
        try {
            String url = cloudinaryService.subirPdf(pdf, CARPETA_VERSIONES_PDF, nombreArchivoPdf(cotizacion));
            fila.setRutaVersionPdf(url);
            seguimientoCotizacionRepository.save(fila);
        } catch (RuntimeException e) {
            log.error("No se pudo guardar el PDF de la versión de la cotización {}",
                    cotizacion.getIdCotizacion(), e);
        }
    }

    private static boolean versionYaArchivada(SeguimientoCotizacion fila) {
        return fila == null
                || (fila.getRutaVersionPdf() != null && !fila.getRutaVersionPdf().isBlank());
    }

    private boolean puedeEditar(Cotizacion cotizacion) {
        if (cotizacion.getEstadoCotizacion() == null) {
            return false;
        }
        String codigo = cotizacion.getEstadoCotizacion().getCodigoEstado();
        if (CodigoEstadoCotizacion.BORRADOR.name().equalsIgnoreCase(codigo)) {
            return true;
        }
        if (!CodigoEstadoCotizacion.EN_NEGOCIACION.name().equalsIgnoreCase(codigo)) {
            return false;
        }
        return seguimientoCotizacionRepository.findByCotizacion(cotizacion.getIdCotizacion()).stream()
                .filter(s -> s.getEstadoCotizacion() != null
                        && CodigoEstadoCotizacion.EN_NEGOCIACION.name()
                                .equalsIgnoreCase(s.getEstadoCotizacion().getCodigoEstado()))
                .max(Comparator
                        .comparing(SeguimientoCotizacion::getFechaEvento, Comparator.nullsFirst(Comparator.naturalOrder()))
                        .thenComparing(s -> s.getIdSeguimiento() == null ? 0L : s.getIdSeguimiento()))
                .map(s -> (s.getMedio() != null && !s.getMedio().isBlank()) || s.getFechaRespuesta() != null)
                .orElse(false);
    }

    private Cotizacion obtenerOLanzar(Long idCotizacion) {
        return cotizacionRepository.findById(idCotizacion)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Cotización no encontrada"));
    }

    private Authentication autenticacionActual() {
        return SecurityContextHolder.getContext().getAuthentication();
    }

    private Usuario usuarioActual() {
        Authentication authentication = autenticacionActual();

        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken
                || authentication.getName() == null
                || authentication.getName().isBlank()) {

            throw new AuthenticationCredentialsNotFoundException(
                    "No hay un usuario autenticado en la petición");
        }

        Usuario usuario = usuarioRepository
                .findByNombreUsuario(authentication.getName())
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Usuario autenticado no encontrado"));

        fijarAuditoriaBD(usuario.getNombreUsuario());

        return usuario;
    }

    /**
     * Establece variables locales de auditoría para los triggers
     * de PostgreSQL durante la transacción actual.
     */
    private void fijarAuditoriaBD(String nombreUsuario) {
        entityManager.createNativeQuery(
                        "select set_config('app.user', :u, true), "
                                + "set_config('app.process', :p, true)")
                .setParameter("u", nombreUsuario)
                .setParameter("p", "FRM_COTIZACION")
                .getSingleResult();
    }

    // ------------------------------------------------------------
    // Consultas auxiliares
    // ------------------------------------------------------------

    private Map<Long, TotalesCotizacionProjection> cargarTotales(
            Collection<Cotizacion> cotizaciones) {

        Map<Long, TotalesCotizacionProjection> totales = new HashMap<>();

        if (cotizaciones == null || cotizaciones.isEmpty()) {
            return totales;
        }

        List<Long> ids = cotizaciones.stream()
                .map(Cotizacion::getIdCotizacion)
                .toList();

        for (TotalesCotizacionPorIdProjection total :
                cotizacionRepository.findTotalesPorCotizaciones(ids)) {

            totales.put(total.getIdCotizacion(), total);
        }

        return totales;
    }

    private String resolverCodigoCotizacion(Cotizacion cotizacion) {
        String codigo = cotizacionRepository
                .findCodigoCotizacionGenerado(cotizacion.getIdCotizacion())
                .orElse(null);

        if (codigo == null || codigo.isBlank()) {
            codigo = "COT-" + cotizacion.getIdCotizacion();
            cotizacion.setCodigoCotizacion(codigo);
            cotizacionRepository.save(cotizacion);
        }

        return codigo;
    }

    private Long resolverIdCliente(CotizacionRequest request) {
        Long id = request.getIdCliente() != null
                ? request.getIdCliente()
                : request.getClienteId();

        if (id == null) {
            throw new BusinessException("Debe indicar el cliente");
        }

        return id;
    }

    private Integer resolverIdMoneda(CotizacionRequest request) {
        if (request.getIdMoneda() != null) {
            return request.getIdMoneda();
        }

        String codigo = request.getMoneda();

        if (codigo == null || codigo.isBlank()) {
            throw new BusinessException("Debe indicar la moneda");
        }

        return monedaRepository
                .findByCodigoMoneda(codigo.trim().toUpperCase(Locale.ROOT))
                .map(Moneda::getIdMoneda)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Moneda no encontrada: " + codigo));
    }

    private Integer resolverIdCondicionPago(CotizacionRequest request) {
        if (request.getIdCondicionPago() != null) {
            return request.getIdCondicionPago();
        }

        String codigo = request.getCondicionPago();

        if (codigo == null || codigo.isBlank()) {
            throw new BusinessException(
                    "Debe indicar la condición de pago");
        }

        String normalizado = codigo.trim();

        Optional<CondicionPago> condicion =
                condicionPagoRepository.findByNombreCondicion(normalizado);

        if (condicion.isEmpty()) {
            condicion = condicionPagoRepository
                    .findFirstByNombreCondicionIgnoreCase(normalizado);
        }

        if (condicion.isEmpty()) {
            Short dias = diasCreditoDe(normalizado);

            if (dias != null) {
                condicion = condicionPagoRepository
                        .findFirstByDiasCreditoAndStatusOrderByIdCondicionPagoAsc(
                                dias, "A");
            }
        }

        return condicion
                .map(CondicionPago::getIdCondicionPago)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Condición de pago no encontrada: " + codigo));
    }

    private Short diasCreditoDe(String codigo) {
        if (codigo == null) {
            return null;
        }

        String texto = codigo.trim().toUpperCase(Locale.ROOT);

        if ("CONTADO".equals(texto) || "AL_CONTADO".equals(texto)) {
            return Short.valueOf((short) 0);
        }

        Matcher matcher = Pattern
                .compile("^(?:CREDITO[_\\s-]*)?(\\d{1,3})$")
                .matcher(texto);

        if (matcher.matches()) {
            return Short.valueOf(matcher.group(1));
        }

        return null;
    }

    private CotizacionResponse mover(
            Cotizacion cotizacion,
            CodigoEstadoCotizacion codigo,
            String proceso,
            String comentario) {

        Usuario usuario = usuarioActual();
        EstadoCotizacion destino = estadoDe(codigo);
        aplicarEstado(cotizacion, destino, usuario, proceso);
        cotizacionRepository.save(cotizacion);
        registrarSeguimiento(cotizacion, destino, usuario, comentario);
        return toResponseDetalle(cotizacion);
    }

    private void aplicarEstado(
            Cotizacion cotizacion,
            EstadoCotizacion destino,
            Usuario usuario,
            String proceso) {

        cotizacion.setEstadoCotizacion(destino);
        cotizacion.setUserUpdate(usuario.getNombreUsuario());
        cotizacion.setProcessUpdate(proceso);
        cotizacion.setDateUpdate(LocalDateTime.now());
    }

    private EstadoCotizacion estadoDe(CodigoEstadoCotizacion codigo) {
        return estadoCotizacionRepository.findByCodigoEstado(codigo.name())
                .orElseThrow(() -> new BusinessException(
                        "No existe el estado " + codigo.name() + " configurado"));
    }

    private EstadoCotizacion buscarEstado(String codigoEstado) {
        String normalizado = codigoEstado.trim();

        Optional<EstadoCotizacion> estado =
                estadoCotizacionRepository.findByCodigoEstado(normalizado);

        if (estado.isEmpty()) {
            estado = estadoCotizacionRepository
                    .findFirstByCodigoEstadoIgnoreCase(normalizado);
        }

        return estado.orElseThrow(() ->
                new ResourceNotFoundException(
                        "Estado no encontrado: " + codigoEstado));
    }

    /**
     * Propuesta C1, pendiente de confirmar. USD valida el par propuesto contra
     * tipo_cambio. PEN ignora esos campos y usa el vigente. EUR no llega aquí:
     * la cotización solo admite soles o dólares.
     * La cotización todavía no existe: no se reutiliza un tipoCambioUsado previo.
     */
    private BigDecimal tipoCambioAlCrear(Moneda moneda, CotizacionRequest request) {
        if (!esUsd(moneda)) {
            return tipoCambioCotizacion.vigente();
        }
        boolean traeValor = request.getTipoCambio() != null;
        boolean traeFecha = request.getFechaTipoCambio() != null;
        if (traeValor != traeFecha) {
            throw new BusinessException("Indica el tipo de cambio y su fecha");
        }
        if (!traeValor) {
            log.warn("Alta USD sin tipo de cambio propuesto; se usa el vigente de forma transitoria");
            return tipoCambioCotizacion.vigente();
        }
        return validarTipoCambioPropuesto(request.getTipoCambio(), request.getFechaTipoCambio());
    }

    /** Una cotización guardada conserva su cambio. Solo un null antiguo acepta uno nuevo ya validado. */
    private void conservarTipoCambio(Cotizacion cotizacion, Moneda moneda, CotizacionRequest request) {
        BigDecimal guardado = cotizacion.getTipoCambioUsado();
        BigDecimal propuesto = request.getTipoCambio();
        if (guardado != null) {
            if (propuesto != null && !mismaEscala(guardado, propuesto)) {
                throw new BusinessException("El tipo de cambio de una cotización guardada no se modifica");
            }
            return;
        }
        boolean traeValor = propuesto != null;
        boolean traeFecha = request.getFechaTipoCambio() != null;
        if (!traeValor && !traeFecha) {
            return;
        }
        if (traeValor != traeFecha) {
            throw new BusinessException("Indica el tipo de cambio y su fecha");
        }
        if (!esUsd(moneda)) {
            return;
        }
        cotizacion.setTipoCambioUsado(validarTipoCambioPropuesto(propuesto, request.getFechaTipoCambio()));
    }

    private BigDecimal validarTipoCambioPropuesto(BigDecimal propuesto, LocalDate fecha) {
        TipoCambio fila = tipoCambioRepository
                .findByMoneda_CodigoMonedaAndFecha(TipoCambioService.MONEDA_USD, fecha)
                .orElseThrow(() -> new BusinessException(MENSAJE_TIPO_CAMBIO));
        if (fila.getValor() == null || !mismaEscala(fila.getValor(), propuesto)) {
            throw new BusinessException(MENSAJE_TIPO_CAMBIO);
        }
        return fila.getValor().setScale(4, RoundingMode.HALF_UP);
    }

    private ContactoTercero resolverContacto(Cliente cliente, Long idContacto) {
        if (idContacto == null) {
            return null;
        }
        ContactoTercero contacto = contactoTerceroRepository.findById(idContacto)
                .orElseThrow(() -> new ResourceNotFoundException("Contacto no encontrado"));
        if (!contacto.getTercero().getIdTercero()
                .equals(cliente.getTercero().getIdTercero())) {
            throw new BusinessException("El contacto no pertenece a este cliente");
        }
        return contacto;
    }

    private static void exigirMonedaCotizacion(Moneda moneda) {
        String codigo = moneda == null || moneda.getCodigoMoneda() == null
                ? ""
                : moneda.getCodigoMoneda().trim();
        if (!"PEN".equalsIgnoreCase(codigo)
                && !TipoCambioService.MONEDA_USD.equalsIgnoreCase(codigo)) {
            throw new BusinessException(MENSAJE_MONEDA);
        }
    }

    private static boolean esUsd(Moneda moneda) {
        return moneda != null
                && moneda.getCodigoMoneda() != null
                && TipoCambioService.MONEDA_USD.equalsIgnoreCase(moneda.getCodigoMoneda().trim());
    }

    private static boolean mismaEscala(BigDecimal guardado, BigDecimal propuesto) {
        return guardado.setScale(4, RoundingMode.HALF_UP)
                .compareTo(propuesto.setScale(4, RoundingMode.HALF_UP)) == 0;
    }

    /**
     * El precio de venta es el del request. El costo y el margen, si vienen,
     * se guardan tal cual y no se usan para recalcular ese precio.
     */
    private static void exigirImportes(List<CotizacionDetalleRequest> lineas) {
        BigDecimal total = BigDecimal.ZERO;
        for (CotizacionDetalleRequest linea : lineas) {
            if (linea.getCantidad() == null || linea.getCantidad().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessException("La cantidad debe ser mayor a 0");
            }
            if (linea.getPrecioUnitario() == null || linea.getPrecioUnitario().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException("El precio no puede ser negativo");
            }
            if (linea.getCostoUnitario() != null && linea.getCostoUnitario().compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException("El costo unitario no puede ser negativo");
            }
            if (linea.getMargenPorcentaje() != null
                    && (linea.getMargenPorcentaje().compareTo(BigDecimal.ZERO) < 0
                            || linea.getMargenPorcentaje().compareTo(new BigDecimal("90")) > 0)) {
                throw new BusinessException("El margen debe estar entre 0 y 90");
            }
            BigDecimal descuento = linea.getDescuentoUnitario() != null
                    ? linea.getDescuentoUnitario()
                    : BigDecimal.ZERO;
            if (descuento.compareTo(BigDecimal.ZERO) < 0) {
                throw new BusinessException("El descuento no puede ser negativo");
            }
            if (descuento.compareTo(linea.getPrecioUnitario()) > 0) {
                throw new BusinessException("El descuento no puede ser mayor que el precio");
            }
            total = total.add(linea.getCantidad().multiply(linea.getPrecioUnitario().subtract(descuento)));
        }
        if (total.compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessException("El total de la cotización no puede ser negativo");
        }
    }

    private List<CotizacionDetalleRequest> resolverLineas(
            CotizacionRequest request) {

        List<CotizacionDetalleRequest> lineas =
                request.getLineas() != null
                        ? request.getLineas()
                        : request.getDetalles();

        if (lineas == null || lineas.isEmpty()) {
            throw new BusinessException(
                    "La cotización debe tener al menos una línea");
        }

        return lineas;
    }

    /** Las líneas anteriores quedan inactivas. Las nuevas usan la misma construcción del alta. */
    private void reemplazarLineas(
            Cotizacion cotizacion,
            List<CotizacionDetalleRequest> lineas,
            String usuario) {

        LocalDateTime ahora = LocalDateTime.now();
        for (CotizacionDetalle anterior : cotizacionDetalleRepository.findByCotizacion(cotizacion.getIdCotizacion())) {
            anterior.setStatus("I");
            anterior.setUserUpdate(usuario);
            anterior.setProcessUpdate("ACTUALIZAR_COTIZACION");
            anterior.setDateUpdate(ahora);
            cotizacionDetalleRepository.save(anterior);
        }
        cotizacionDetalleRepository.flush();
        for (CotizacionDetalleRequest lineaRequest : lineas) {
            cotizacionDetalleRepository.save(construirLinea(cotizacion, lineaRequest, usuario));
        }
        cotizacionDetalleRepository.flush();
    }

    // ------------------------------------------------------------
    // Conversión de entidades a respuestas
    // ------------------------------------------------------------

    private CotizacionResponse toResponse(
            Cotizacion cotizacion,
            Map<Long, TotalesCotizacionProjection> totalesPorCotizacion) {

        TotalesCotizacionProjection totales =
                totalesPorCotizacion.get(cotizacion.getIdCotizacion());

        return construirResponse(cotizacion, totales, null, false);
    }

    private CotizacionResponse toResponseDetalle(Cotizacion cotizacion) {
        TotalesCotizacionProjection totales = cotizacionRepository
                .findTotalesByCotizacion(cotizacion.getIdCotizacion())
                .orElse(null);

        return construirResponse(cotizacion, totales, null, true);
    }

    private CotizacionResponse toResponseDetalle(
            Cotizacion cotizacion,
            String codigoGenerado) {

        TotalesCotizacionProjection totales = cotizacionRepository
                .findTotalesByCotizacion(cotizacion.getIdCotizacion())
                .orElse(null);

        return construirResponse(
                cotizacion, totales, codigoGenerado, true);
    }

    private CotizacionResponse construirResponse(
            Cotizacion c,
            TotalesCotizacionProjection totales,
            String codigoGenerado,
            boolean conDetalle) {

        BigDecimal subtotal =
                totales != null && totales.getSubtotal() != null
                        ? totales.getSubtotal()
                        : BigDecimal.ZERO;

        BigDecimal igv =
                totales != null && totales.getIgv() != null
                        ? totales.getIgv()
                        : BigDecimal.ZERO;

        BigDecimal total =
                totales != null && totales.getTotal() != null
                        ? totales.getTotal()
                        : BigDecimal.ZERO;

        String nombreCliente = obtenerNombreCliente(c);

        String codigoEstado = c.getEstadoCotizacion() != null
                ? CodigoEstadoCotizacion.visible(c.getEstadoCotizacion().getCodigoEstado())
                : null;

        String nombreEstado = c.getEstadoCotizacion() != null
                ? c.getEstadoCotizacion().getNombreEstado()
                : null;
        if (CodigoEstadoCotizacion.ACEPTADA_CLIENTE.name().equals(codigoEstado)
                && c.getEstadoCotizacion() != null
                && "APROBADA".equalsIgnoreCase(c.getEstadoCotizacion().getCodigoEstado())
                && (nombreEstado == null || "Aprobada".equalsIgnoreCase(nombreEstado.trim()))) {
            nombreEstado = "Aceptada por el cliente";
        }

        String codigoMoneda = c.getMoneda() != null
                ? c.getMoneda().getCodigoMoneda()
                : null;

        String simboloMoneda = PdfUtils.simboloMoneda(c.getMoneda());

        CotizacionResponse.CotizacionResponseBuilder builder =
                CotizacionResponse.builder()
                        .idCotizacion(c.getIdCotizacion())
                        .id(c.getIdCotizacion())
                        .codigoCotizacion(
                                codigoGenerado != null
                                        ? codigoGenerado
                                        : c.getCodigoCotizacion())
                        .codigo(
                                codigoGenerado != null
                                        ? codigoGenerado
                                        : c.getCodigoCotizacion())
                        .idCliente(
                                c.getCliente() != null
                                        ? c.getCliente().getIdCliente()
                                        : null)
                        .idContacto(
                                c.getContacto() != null
                                        ? c.getContacto().getIdContacto()
                                        : null)
                        .idUsuarioVendedor(
                                c.getUsuarioVendedor() != null
                                        ? c.getUsuarioVendedor().getIdUsuario()
                                        : null)
                        .idEstadoCotizacion(
                                c.getEstadoCotizacion() != null
                                        ? c.getEstadoCotizacion()
                                                .getIdEstadoCotizacion()
                                        : null)
                        .idMoneda(
                                c.getMoneda() != null
                                        ? c.getMoneda().getIdMoneda()
                                        : null)
                        .idCondicionPago(
                                c.getCondicionPago() != null
                                        ? c.getCondicionPago()
                                                .getIdCondicionPago()
                                        : null)
                        .idSectorEconomico(
                                c.getSectorEconomico() != null
                                        ? c.getSectorEconomico()
                                                .getIdSectorEconomico()
                                        : null)
                        .clienteRazonSocial(nombreCliente)
                        .clienteNombre(nombreCliente)
                        .cliente(nombreCliente)
                        .clienteEmail(obtenerCorreoCliente(c))
                        .fechaCotizacion(c.getFechaCotizacion())
                        .fechaValidez(c.getFechaValidez())
                        .fechaEnvio(c.getFechaEnvio())
                        .fechaCreacion(c.getDateCreate())
                        .estado(nombreEstado)
                        .estadoCodigo(codigoEstado)
                        .estadoCotizacion(codigoEstado)
                        .condicionPago(
                                c.getCondicionPago() != null
                                        ? c.getCondicionPago()
                                                .getNombreCondicion()
                                        : null)
                        .subtotal(subtotal)
                        .igv(igv)
                        .total(total)
                        .porcentajeIgv(c.getPorcentajeIgv())
                        // El campo moneda utiliza el código ISO.
                        .moneda(codigoMoneda)
                        .monedaCodigo(codigoMoneda)
                        .monedaSimbolo(simboloMoneda)
                        .monedaNombre(
                                c.getMoneda() != null
                                        ? c.getMoneda().getNombreMoneda()
                                        : null)
                        .observaciones(c.getObservaciones())
                        .tipoCambioUsado(c.getTipoCambioUsado())
                        .puedeEditar(conDetalle && puedeEditar(c));

        // Hoy la cotización no guarda margen ni precio de proveedor (null).
        // Este es el único sitio que puede copiarlos al JSON.
        VisibilidadMargen.aplicar(builder, null, null, autenticacionActual());

        if (conDetalle) {
            builder.detalles(
                    cotizacionDetalleRepository
                            .findByCotizacion(c.getIdCotizacion())
                            .stream()
                            .map(this::toLineaResponse)
                            .toList());

            builder.seguimientos(
                    mapearSeguimientos(
                            seguimientoCotizacionRepository
                                    .findByCotizacion(c.getIdCotizacion())));

            builder.adjuntos(
                    adjuntoCotizacionRepository
                            .findByCotizacion(c.getIdCotizacion())
                            .stream()
                            .map(this::toAdjuntoResponse)
                            .toList());
        }

        return builder.build();
    }

    /**
     * La consulta de seguimiento se espera en orden descendente.
     * Se utiliza el registro anterior de la lista para representar
     * el estado anterior de cada evento.
     */
    private List<SeguimientoCotizacionResponse> mapearSeguimientos(
            List<SeguimientoCotizacion> seguimientos) {

        List<SeguimientoCotizacionResponse> respuesta =
                new ArrayList<>(seguimientos.size());

        for (int i = 0; i < seguimientos.size(); i++) {
            SeguimientoCotizacion actual = seguimientos.get(i);

            String calculado = i + 1 < seguimientos.size()
                    ? codigoEstadoDe(seguimientos.get(i + 1))
                    : null;
            String guardado = actual.getEstadoAnterior() != null
                    ? CodigoEstadoCotizacion.visible(actual.getEstadoAnterior().getCodigoEstado())
                    : null;
            String estadoAnterior = guardado != null ? guardado : calculado;

            respuesta.add(
                    toSeguimientoResponse(actual, estadoAnterior));
        }

        return respuesta;
    }

    private String codigoEstadoDe(SeguimientoCotizacion seguimiento) {
        return seguimiento.getEstadoCotizacion() != null
                ? CodigoEstadoCotizacion.visible(seguimiento.getEstadoCotizacion().getCodigoEstado())
                : null;
    }

    /**
     * Obtiene el correo del contacto asignado o, si no existe,
     * el correo del tercero asociado al cliente.
     */
    private String obtenerCorreoCliente(Cotizacion c) {
        try {
            if (c.getContacto() != null
                    && c.getContacto().getCorreo() != null
                    && !c.getContacto().getCorreo().isBlank()) {

                return c.getContacto().getCorreo();
            }

            if (c.getCliente() != null
                    && c.getCliente().getTercero() != null
                    && c.getCliente().getTercero().getCorreo() != null
                    && !c.getCliente().getTercero().getCorreo().isBlank()) {

                return c.getCliente().getTercero().getCorreo();
            }
        } catch (Exception e) {
            log.warn(
                    "Error obteniendo correo del cliente para cotización {}: {}",
                    c.getIdCotizacion(),
                    e.getMessage());
        }

        return null;
    }

    private SeguimientoCotizacionResponse toSeguimientoResponse(
            SeguimientoCotizacion s,
            String estadoAnterior) {

        String codigoEstado = s.getEstadoCotizacion() != null
                ? CodigoEstadoCotizacion.visible(s.getEstadoCotizacion().getCodigoEstado())
                : null;

        String nombreEstado = s.getEstadoCotizacion() != null
                ? s.getEstadoCotizacion().getNombreEstado()
                : null;

        String usuario = s.getUsuario() != null
                ? s.getUsuario().getNombreUsuario()
                : null;

        return SeguimientoCotizacionResponse.builder()
                .idSeguimiento(s.getIdSeguimiento())
                .id(s.getIdSeguimiento())
                .idEstadoCotizacion(
                        s.getEstadoCotizacion() != null
                                ? s.getEstadoCotizacion()
                                        .getIdEstadoCotizacion()
                                : null)
                .estado(nombreEstado)
                .estadoCodigo(codigoEstado)
                .estadoNuevo(codigoEstado)
                .estadoAnterior(estadoAnterior)
                .usuario(usuario)
                .usuarioNombre(usuario)
                .fechaEvento(s.getFechaEvento() != null ? s.getFechaEvento().atZone(java.time.ZoneId.systemDefault()).toInstant() : null)
                .fecha(s.getFechaEvento() != null ? s.getFechaEvento().atZone(java.time.ZoneId.systemDefault()).toInstant() : null)
                .comentario(s.getComentario())
                .observaciones(s.getComentario())
                .fechaRespuesta(s.getFechaRespuesta())
                .medio(s.getMedio())
                .medioDetalle(s.getMedioDetalle())
                .rutaAdjunto(s.getRutaAdjunto())
                .rutaVersionPdf(s.getRutaVersionPdf())
                .idAdjunto(s.getAdjunto() == null ? null : s.getAdjunto().getIdAdjunto())
                .build();
    }

    private AdjuntoCotizacionResponse toAdjuntoResponse(
            AdjuntoCotizacion a) {

        return AdjuntoCotizacionResponse.builder()
                .idAdjunto(a.getIdAdjunto())
                .id(a.getIdAdjunto())
                .nombreArchivo(a.getNombreArchivo())
                .urlArchivo(a.getUrlArchivo())
                .urlCloudinary(a.getUrlArchivo())
                .tipoArchivo(extensionDe(a.getNombreArchivo()))
                // La tabla no almacena el tamaño del archivo.
                .tamanio(0L)
                .fechaSubida(fechaSubida(a.getDateCreate()))
                .subidoPor(a.getUserCreate())
                .build();
    }

    private static Instant fechaSubida(LocalDateTime dateCreate) {
        return dateCreate == null ? null : dateCreate.atZone(ZoneId.systemDefault()).toInstant();
    }

    private String extensionDe(String nombreArchivo) {
        if (nombreArchivo == null) {
            return null;
        }

        int punto = nombreArchivo.lastIndexOf('.');

        return punto >= 0 && punto < nombreArchivo.length() - 1
                ? nombreArchivo.substring(punto + 1).toLowerCase(Locale.ROOT)
                : null;
    }

    // ------------------------------------------------------------
    // Correo y nombre del cliente
    // ------------------------------------------------------------

    private String construirCuerpoCorreo(
            Cotizacion c,
            EnviarCotizacionRequest request,
            boolean html) {

        TotalesCotizacionProjection totales = cotizacionRepository
                .findTotalesByCotizacion(c.getIdCotizacion())
                .orElse(null);

        BigDecimal total =
                totales != null && totales.getTotal() != null
                        ? totales.getTotal()
                        : BigDecimal.ZERO;

        String totalStr = PdfUtils.formatearMonto(total);
        String simbolo = PdfUtils.simboloMoneda(c.getMoneda());

        String codigo = c.getCodigoCotizacion() != null ? c.getCodigoCotizacion() : "-";
        String cliente = obtenerNombreCliente(c);
        String fechaCot = c.getFechaCotizacion() != null
                ? c.getFechaCotizacion().format(FMT_FECHA)
                : "-";
        String fechaVal = c.getFechaValidez() != null
                ? c.getFechaValidez().format(FMT_FECHA)
                : "-";
        String mensaje = request.getMensaje() != null ? request.getMensaje().trim() : "";

        if (!html) {
            StringBuilder sb = new StringBuilder();
            if (!mensaje.isEmpty()) {
                sb.append(mensaje).append("\n\n");
            }
            sb.append("Cotización ").append(codigo).append(" — ").append(cliente).append("\n")
                    .append("Fecha: ").append(fechaCot).append(" · Válida hasta: ").append(fechaVal);
            if (request.isIncluirDetalles()) {
                sb.append("\nTotal: ").append(simbolo).append(" ").append(totalStr);
            }
            sb.append("\n\nAdjuntamos la cotización en PDF.\n\nGenLogs S.A.C. - General Logistic Solutions");
            return sb.toString();
        }

        // HTML: el mensaje lo escribe el usuario, así que se escapa y se respetan sus saltos de línea.
        StringBuilder filas = new StringBuilder()
                .append(filaCorreo("Cotización", escaparHtml(codigo)))
                .append(filaCorreo("Cliente", escaparHtml(cliente)))
                .append(filaCorreo("Fecha", fechaCot))
                .append(filaCorreo("Válida hasta", fechaVal));
        if (request.isIncluirDetalles()) {
            filas.append(filaCorreo("Total", "<strong>" + escaparHtml(simbolo + " " + totalStr) + "</strong>"));
        }

        return "<div style=\"font-family:Arial,Helvetica,sans-serif;font-size:14px;line-height:22px;color:#1F2937;max-width:560px;\">"
                + (mensaje.isEmpty() ? "" : "<p style=\"margin:0 0 18px 0;\">" + escaparHtml(mensaje).replace("\n", "<br>") + "</p>")
                + "<table role=\"presentation\" cellpadding=\"0\" cellspacing=\"0\" border=\"0\" "
                + "style=\"border:1px solid #E5E7EB;border-radius:8px;margin:0 0 18px 0;\">" + filas + "</table>"
                + "<p style=\"margin:0 0 18px 0;\">Adjuntamos la cotización en PDF.</p>"
                + "<p style=\"margin:0;font-size:12px;color:#6B7280;\">GenLogs S.A.C. · General Logistic Solutions</p>"
                + "</div>";
    }

    private static String filaCorreo(String etiqueta, String valorHtml) {
        return "<tr><td style=\"padding:6px 14px;color:#6B7280;\">" + etiqueta + "</td>"
                + "<td style=\"padding:6px 14px;\">" + valorHtml + "</td></tr>";
    }

    private static String escaparHtml(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private String obtenerNombreCliente(Cotizacion c) {
        try {
            if (c.getCliente() != null
                    && c.getCliente().getTercero() != null) {

                String razonSocial =
                        c.getCliente().getTercero().getRazonSocial();

                if (razonSocial != null && !razonSocial.isBlank()) {
                    return razonSocial;
                }

                String documento =
                        c.getCliente().getTercero().getNumeroDocumento();

                if (documento != null && !documento.isBlank()) {
                    return documento;
                }
            }
        } catch (Exception e) {
            log.warn(
                    "Error obteniendo nombre de cliente para cotización {}: {}",
                    c.getIdCotizacion(),
                    e.getMessage());
        }

        return "Cliente";
    }

    // ------------------------------------------------------------
    // Detalles e importes
    // ------------------------------------------------------------

    private CotizacionDetalleResponse toLineaResponse(
            CotizacionDetalle d) {

        String nombreProducto = d.getProducto() != null
                ? d.getProducto().getNombreProducto()
                : null;

        String nombreServicio = d.getServicio() != null
                ? d.getServicio().getNombreServicio()
                : null;

        BigDecimal importe = d.getImporteLinea() != null
                ? d.getImporteLinea()
                : calcularImporteLinea(d);
        boolean veMargen = VisibilidadMargen.puedeVerMargen(autenticacionActual());

        return CotizacionDetalleResponse.builder()
                .idCotizacionDetalle(d.getIdCotizacionDetalle())
                .id(d.getIdCotizacionDetalle())
                .idProducto(
                        d.getProducto() != null
                                ? d.getProducto().getIdProducto()
                                : null)
                .productoNombre(nombreProducto)
                .producto(nombreProducto)
                .idServicio(
                        d.getServicio() != null
                                ? d.getServicio().getIdServicio()
                                : null)
                .servicioNombre(nombreServicio)
                .servicio(nombreServicio)
                .idUnidadMedida(
                        d.getUnidadMedida() != null
                                ? d.getUnidadMedida().getIdUnidadMedida()
                                : null)
                .unidadMedida(
                        d.getUnidadMedida() != null
                                ? d.getUnidadMedida().getNombreUnidad()
                                : null)
                .descripcionPersonalizada(d.getDescripcionPersonalizada())
                .descripcion(d.getDescripcionPersonalizada())
                .cantidad(d.getCantidad())
                .precioUnitario(d.getPrecioUnitario())
                .costoUnitario(veMargen ? d.getCostoUnitario() : null)
                .margenPorcentaje(veMargen ? d.getMargenPorcentaje() : null)
                .descuentoUnitario(d.getDescuentoUnitario())
                .importeLinea(importe)
                .subtotal(importe)
                .origen(d.getOrigen())
                .idSourcing(d.getIdSourcing())
                .build();
    }

    /**
     * Importe de la línea: cantidad por precio menos descuento unitario.
     */
    private BigDecimal calcularImporteLinea(CotizacionDetalle d) {
        BigDecimal cantidad = d.getCantidad() != null
                ? d.getCantidad()
                : BigDecimal.ZERO;

        BigDecimal precio = d.getPrecioUnitario() != null
                ? d.getPrecioUnitario()
                : BigDecimal.ZERO;

        BigDecimal descuento = d.getDescuentoUnitario() != null
                ? d.getDescuentoUnitario()
                : BigDecimal.ZERO;

        return cantidad.multiply(precio.subtract(descuento))
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Datos preparados dentro de la transacción previa al envío de correo.
     */
    private record DatosEnvio(
            String nombreCliente,
            String cuerpoTexto,
            String cuerpoHtml,
            Usuario usuario,
            String nombrePdf,
            byte[] pdf) {
    }

    /** "Cotizacion-20261028-01ADM.pdf" (sin tildes ni espacios para los clientes de correo). */
    private static String nombreArchivoPdf(Cotizacion c) {
        String codigo = c.getCodigoCotizacion() != null && !c.getCodigoCotizacion().isBlank()
                ? c.getCodigoCotizacion()
                : String.valueOf(c.getIdCotizacion());
        return "Cotizacion-" + codigo.replaceAll("[^A-Za-z0-9_-]", "") + ".pdf";
    }
}