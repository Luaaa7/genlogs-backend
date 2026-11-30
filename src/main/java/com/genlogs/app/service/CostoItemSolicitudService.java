package com.genlogs.app.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.genlogs.app.dto.gestion.ItemIdentificacionResponse;
import com.genlogs.app.dto.gestion.RegistrarCostoItemRequest;
import com.genlogs.app.enums.EstadoSolicitud;
import com.genlogs.app.enums.TipoEventoSolicitud;
import com.genlogs.app.enums.TipoPlazo;
import com.genlogs.app.exception.BusinessException;
import com.genlogs.app.exception.EstadoNoPermitidoException;
import com.genlogs.app.exception.ResourceNotFoundException;
import com.genlogs.app.model.Moneda;
import com.genlogs.app.model.SolicitudCotizacion;
import com.genlogs.app.model.SolicitudItem;
import com.genlogs.app.model.Usuario;
import com.genlogs.app.repository.MonedaRepository;
import com.genlogs.app.repository.SolicitudCotizacionRepository;
import com.genlogs.app.repository.UsuarioRepository;
import com.genlogs.app.sourcing.CostoPuestoLima;
import com.genlogs.app.sourcing.EstadoSourcing;
import com.genlogs.app.sourcing.HistorialSourcing;
import com.genlogs.app.sourcing.HistorialSourcingRepository;
import com.genlogs.app.sourcing.MetodoBusqueda;
import com.genlogs.app.sourcing.OrigenMarcaUtil;

/**
 * Guarda el costo hallado de un ítem sin URL. Reutiliza {@link CostoPuestoLima}
 * y deja una sola referencia vigente: las anteriores pasan a DESCARTADO y no se borran.
 * Si algún ítem queda IMPORTADO y el plazo es COMUN, el plazo pasa a IMPORTADO
 * sin contar como reclasificación manual.
 */
@Service
public class CostoItemSolicitudService {

    private static final Set<String> FINALES = Set.of(
            EstadoSolicitud.COTIZADA.name(), EstadoSolicitud.RECHAZADA.name(), EstadoSolicitud.CANCELADA.name());

    private final SolicitudCotizacionRepository solicitudRepository;
    private final HistorialSourcingRepository historialRepository;
    private final MonedaRepository monedaRepository;
    private final UsuarioRepository usuarioRepository;
    private final PlazoSolicitud plazo;
    private final BitacoraSolicitud bitacora;
    private final IdentificacionItemService identificacion;

    public CostoItemSolicitudService(SolicitudCotizacionRepository solicitudRepository,
            HistorialSourcingRepository historialRepository, MonedaRepository monedaRepository,
            UsuarioRepository usuarioRepository, PlazoSolicitud plazo, BitacoraSolicitud bitacora,
            IdentificacionItemService identificacion) {
        this.solicitudRepository = solicitudRepository;
        this.historialRepository = historialRepository;
        this.monedaRepository = monedaRepository;
        this.usuarioRepository = usuarioRepository;
        this.plazo = plazo;
        this.bitacora = bitacora;
        this.identificacion = identificacion;
    }

    @Transactional
    public ItemIdentificacionResponse registrar(Long idSolicitud, Long idItem, RegistrarCostoItemRequest req) {
        Usuario yo = usuarioActual();
        SolicitudCotizacion s = solicitud(idSolicitud);
        if (!EstadoSolicitud.EN_REVISION.name().equals(s.getEstadoSolicitud())) {
            throw new EstadoNoPermitidoException(
                    "Solo se registra el costo cuando la solicitud está en búsqueda (está " + s.getEstadoSolicitud() + ")");
        }
        SolicitudItem item = s.getItems().stream()
                .filter(i -> i.getIdSolicitudItem().equals(idItem))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Repuesto no encontrado en esta solicitud"));

        String fuente = codigoFuente(req.fuente());
        String detalle = detalleDeOtro(fuente, req.fuenteDetalle());
        String codigoMoneda = req.moneda().trim().toUpperCase(Locale.ROOT);
        Moneda moneda = monedaRepository.findByCodigoMoneda(codigoMoneda)
                .orElseThrow(() -> new BusinessException("La moneda " + codigoMoneda + " no está registrada"));
        BigDecimal costo = CostoPuestoLima.calcular(req.precio(), codigoMoneda, req.tipoCambio(),
                req.flete(), req.seguro(), req.aduana());
        BigDecimal tcUsado = CostoPuestoLima.esSoles(codigoMoneda) ? null : req.tipoCambio();

        descartarAnteriores(idItem);
        historialRepository.save(HistorialSourcing.builder()
                .solicitudItem(item)
                .fuente(fuente)
                .fuenteDetalle(detalle)
                .metodo(MetodoBusqueda.MANUAL)
                .consulta("Costo ingresado a mano")
                .titulo(item.getDescripcion())
                .marcaTexto(item.getMarcaTexto())
                .numeroParte(item.getNumeroParte())
                .precioRef(req.precio())
                .moneda(moneda)
                .tipoCambioUsado(tcUsado)
                .origen(req.origen())
                .costoPuestoLima(costo)
                .editadoAMano(true)
                .estado(EstadoSourcing.UTIL)
                .marcadaUtilDesde(OrigenMarcaUtil.BUSQUEDA)
                .marcadaUtilPor(yo)
                .marcadaUtilEn(LocalDateTime.now())
                .creadoPor(yo)
                .creadoEn(LocalDateTime.now())
                .build());

        ajustarPlazoSiHayImportado(s, yo);
        return identificacion.items(idSolicitud).stream()
                .filter(i -> idItem.equals(i.idItem()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Repuesto no encontrado en esta solicitud"));
    }

    /** Proveedor local, eBay, Amazon, AliExpress, Alibaba u Otro. Mercado Libre no entra por aquí. */
    static String codigoFuente(String crudo) {
        if (crudo == null || crudo.isBlank()) {
            throw new BusinessException("Indica la fuente");
        }
        String clave = crudo.trim().toUpperCase(Locale.ROOT).replace(" ", "");
        return switch (clave) {
            case "PROVEEDOR", "PROVEEDORLOCAL" -> "PROVEEDOR";
            case "EBAY" -> "EBAY";
            case "AMAZON" -> "AMAZON";
            case "ALIEXPRESS" -> "ALIEXPRESS";
            case "ALIBABA" -> "ALIBABA";
            case "OTRO" -> "OTRO";
            default -> throw new BusinessException(
                    "La fuente debe ser Proveedor local, eBay, Amazon, AliExpress, Alibaba u Otro");
        };
    }

    private static String detalleDeOtro(String fuente, String detalle) {
        if (!"OTRO".equals(fuente)) {
            return null;
        }
        if (detalle == null || detalle.isBlank()) {
            throw new BusinessException("Escribe el nombre de la otra fuente");
        }
        return detalle.trim();
    }

    private void descartarAnteriores(Long idItem) {
        for (HistorialSourcing h : historialRepository.vigentesDe(List.of(idItem))) {
            if (h.getEstado() == EstadoSourcing.CONVERTIDO) {
                continue;
            }
            h.setEstado(EstadoSourcing.DESCARTADO);
            h.setMarcadaUtilDesde(null);
            h.setMarcadaUtilPor(null);
            h.setMarcadaUtilEn(null);
        }
    }

    /**
     * Igual que reclasificar en el cálculo del plazo, pero no suma reclasificaciones
     * y el evento es PLAZO_AUTO.
     */
    private void ajustarPlazoSiHayImportado(SolicitudCotizacion s, Usuario yo) {
        if (!TipoPlazo.COMUN.name().equals(s.getTipoPlazo())) {
            return;
        }
        List<Long> ids = s.getItems().stream().map(SolicitudItem::getIdSolicitudItem).toList();
        boolean importado = historialRepository.vigentesDe(ids).stream()
                .anyMatch(h -> "IMPORTADO".equals(h.getOrigen()));
        if (!importado) {
            return;
        }
        LocalDateTime anterior = s.getFechaLimiteInterna();
        LocalDateTime nueva = plazo.fechaLimite(s.getDateCreate(), TipoPlazo.IMPORTADO);
        s.setTipoPlazo(TipoPlazo.IMPORTADO.name());
        s.setFechaLimiteInterna(nueva);
        s.setUserUpdate(yo.getNombreUsuario());
        s.setProcessUpdate("SOLICITUD_PLAZO_IMPORTADO");
        s.setDateUpdate(LocalDateTime.now());
        solicitudRepository.save(s);
        bitacora.registrar(s.getIdSolicitud(), yo.getIdUsuario(), TipoEventoSolicitud.PLAZO_AUTO,
                "COMUN → IMPORTADO porque un ítem quedó importado. Plazo interno: " + anterior + " → " + nueva);
    }

    private SolicitudCotizacion solicitud(Long id) {
        SolicitudCotizacion s = solicitudRepository.findById(id)
                .filter(x -> x.getStatus() != null && x.getStatus().trim().equals("A"))
                .orElseThrow(() -> new ResourceNotFoundException("Solicitud no encontrada"));
        if (FINALES.contains(s.getEstadoSolicitud())) {
            throw new EstadoNoPermitidoException("La solicitud está " + s.getEstadoSolicitud().toLowerCase(Locale.ROOT)
                    + " y ya no se puede cambiar");
        }
        return s;
    }

    private Usuario usuarioActual() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getName() == null) {
            throw new AccessDeniedException("Sin sesión");
        }
        return usuarioRepository.findByNombreUsuario(auth.getName())
                .filter(u -> u.getCliente() == null)
                .orElseThrow(() -> new AccessDeniedException("Solo el personal interno registra el costo de un repuesto"));
    }
}
