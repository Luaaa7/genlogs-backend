package com.genlogs.app.controller;

import java.time.LocalDateTime;
import java.util.List;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.genlogs.app.dto.gestion.ConfirmarNumeroParteRequest;
import com.genlogs.app.dto.gestion.EventoSolicitudResponse;
import com.genlogs.app.dto.gestion.ItemIdentificacionResponse;
import com.genlogs.app.dto.gestion.MarcarNoCotizableRequest;
import com.genlogs.app.dto.gestion.PausarSolicitudRequest;
import com.genlogs.app.dto.gestion.ReasignarSolicitudRequest;
import com.genlogs.app.dto.gestion.RegistrarCostoItemRequest;
import com.genlogs.app.dto.gestion.ReclasificarSolicitudRequest;
import com.genlogs.app.dto.gestion.SolicitudInternaResponse;
import com.genlogs.app.dto.gestion.SolicitudVencimientoResponse;
import com.genlogs.app.dto.gestion.VincularCotizacionRequest;
import com.genlogs.app.service.CostoItemSolicitudService;
import com.genlogs.app.service.GestionSolicitudService;
import com.genlogs.app.service.IdentificacionItemService;
import com.genlogs.app.service.VencimientoSolicitudService;

import jakarta.validation.Valid;

/**
 * Gestión interna de solicitudes (BE-B). Solo personal interno; el cliente recibe 403.
 *
 * GET   /api/solicitudes/{id}               detalle de una solicitud
 * PATCH /api/solicitudes/{id}/cotizacion    {idCotizacion}; liga la cotización creada desde la solicitud
 * PATCH /api/solicitudes/{id}/iniciar       PENDIENTE → EN_REVISION
 * PATCH /api/solicitudes/{id}/pausar        {motivo, fechaEstimada?} → EN_ESPERA_TERCERO
 * PATCH /api/solicitudes/{id}/reanudar      → EN_REVISION, plazo corrido lo pausado
 * PATCH /api/solicitudes/{id}/reclasificar  {tipoPlazo}; la 2.ª vez solo el Jefe Adm.
 * PATCH /api/solicitudes/{id}/reasignar     {idUsuario}; solo el Jefe Adm.
 * POST  /api/solicitudes/{id}/no-cotizable  {motivo, mensajeCliente}; asistente asignado o Jefe Adm.
 * GET   /api/solicitudes/{id}/historial     cada cambio, en orden
 * GET   /api/solicitudes/vencimiento        abiertas por vencimiento con semáforo (?soloMias=true)
 * GET   /api/solicitudes/{id}/items         repuestos, con el costo vigente si ya se guardó
 * PUT   /api/solicitudes/{id}/items/{idItem}/numero-parte  confirma marca, N.º de parte y equivalentes
 * PUT   /api/solicitudes/{id}/items/{idItem}/costo        costo hallado, sin URL; solo en EN_REVISION
 * 409 si la solicitud ya está cotizada, rechazada o cancelada, o no está en el estado que pide la acción.
 */
@RestController
@RequestMapping("/api/solicitudes")
public class GestionSolicitudController {

    private static final String GESTIONAN = "hasAnyRole('ASISTENTE_LOGISTICO','JEFE_ADMINISTRATIVO')";
    /** Matriz v3.2: ven las solicitudes el Gerente y el Asistente Administrativo; Contador y SST no. */
    private static final String VEN = "hasAnyRole('GERENTE_GENERAL','JEFE_ADMINISTRATIVO','ASISTENTE_LOGISTICO','ASISTENTE_ADMINISTRATIVO')";

    private final GestionSolicitudService gestion;
    private final VencimientoSolicitudService vencimientoService;
    private final IdentificacionItemService identificacion;
    private final CostoItemSolicitudService costoItem;

    public GestionSolicitudController(GestionSolicitudService gestion, VencimientoSolicitudService vencimientoService,
            IdentificacionItemService identificacion, CostoItemSolicitudService costoItem) {
        this.gestion = gestion;
        this.vencimientoService = vencimientoService;
        this.identificacion = identificacion;
        this.costoItem = costoItem;
    }

    @GetMapping("/{id}")
    @PreAuthorize(VEN)
    public ResponseEntity<SolicitudInternaResponse> detalle(@PathVariable Long id) {
        return ResponseEntity.ok(gestion.detalle(id));
    }

    @PatchMapping("/{id}/cotizacion")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<SolicitudInternaResponse> vincularCotizacion(@PathVariable Long id,
            @Valid @RequestBody VincularCotizacionRequest request) {
        return ResponseEntity.ok(gestion.vincularCotizacion(id, request.idCotizacion()));
    }

    @PatchMapping("/{id}/iniciar")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<SolicitudInternaResponse> iniciar(@PathVariable Long id) {
        return ResponseEntity.ok(gestion.iniciar(id));
    }

    @PatchMapping("/{id}/pausar")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<SolicitudInternaResponse> pausar(@PathVariable Long id,
            @Valid @RequestBody PausarSolicitudRequest request) {
        return ResponseEntity.ok(gestion.pausar(id, request.motivo(), request.fechaEstimada()));
    }

    @PatchMapping("/{id}/reanudar")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<SolicitudInternaResponse> reanudar(@PathVariable Long id) {
        return ResponseEntity.ok(gestion.reanudar(id));
    }

    @PatchMapping("/{id}/reclasificar")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<SolicitudInternaResponse> reclasificar(@PathVariable Long id,
            @Valid @RequestBody ReclasificarSolicitudRequest request) {
        return ResponseEntity.ok(gestion.reclasificar(id, request.tipoPlazo()));
    }

    @PostMapping("/{id}/no-cotizable")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<SolicitudInternaResponse> noCotizable(@PathVariable Long id,
            @RequestBody MarcarNoCotizableRequest request) {
        return ResponseEntity.ok(gestion.marcarNoCotizable(id, request));
    }

    @PatchMapping("/{id}/reasignar")
    @PreAuthorize("hasRole('JEFE_ADMINISTRATIVO')")
    public ResponseEntity<SolicitudInternaResponse> reasignar(@PathVariable Long id,
            @Valid @RequestBody ReasignarSolicitudRequest request) {
        return ResponseEntity.ok(gestion.reasignar(id, request.idUsuario()));
    }

    /** Lista interna por vencimiento con semáforo; ?soloMias=true filtra las asignadas a quien consulta. */
    @GetMapping("/vencimiento")
    @PreAuthorize(VEN)
    public ResponseEntity<List<SolicitudVencimientoResponse>> vencimiento(
            @RequestParam(defaultValue = "false") boolean soloMias, Authentication auth) {
        return ResponseEntity.ok(vencimientoService.lista(LocalDateTime.now(), soloMias ? auth.getName() : null));
    }

    /** Repuestos de la solicitud con lo que escribió el cliente y lo confirmado por el asistente. */
    @GetMapping("/{id}/items")
    @PreAuthorize(VEN)
    public ResponseEntity<List<ItemIdentificacionResponse>> items(@PathVariable Long id) {
        return ResponseEntity.ok(identificacion.items(id));
    }

    /** Costo hallado sin URL. Una sola referencia vigente por ítem; las anteriores quedan DESCARTADO. */
    @PutMapping("/{id}/items/{idItem}/costo")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<ItemIdentificacionResponse> registrarCosto(@PathVariable Long id, @PathVariable Long idItem,
            @Valid @RequestBody RegistrarCostoItemRequest request) {
        return ResponseEntity.ok(costoItem.registrar(id, idItem, request));
    }

    /** El asistente confirma o corrige marca, N.º de parte, GTIN y equivalentes de un repuesto (D-01). */
    @PutMapping("/{id}/items/{idItem}/numero-parte")
    @PreAuthorize(GESTIONAN)
    public ResponseEntity<ItemIdentificacionResponse> confirmarNumeroParte(@PathVariable Long id,
            @PathVariable Long idItem, @Valid @RequestBody ConfirmarNumeroParteRequest request) {
        return ResponseEntity.ok(identificacion.confirmar(id, idItem, request));
    }

    @GetMapping("/{id}/historial")
    @PreAuthorize(VEN)
    public ResponseEntity<List<EventoSolicitudResponse>> historial(@PathVariable Long id) {
        return ResponseEntity.ok(gestion.historial(id));
    }
}
