package com.genlogs.app.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Lo que ve el cliente en el portal. Sin margen, costo, precio de proveedor ni datos internos. */
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class PortalCotizacionResponse {

    private Long id;
    private String codigo;
    private LocalDate fechaCotizacion;
    private LocalDate fechaValidez;
    private String estado;
    /** Código del estado, el mismo texto que CotizacionResponse.estadoCodigo. */
    private String codigoEstado;
    /** True solo si el cliente todavía puede aprobar o rechazar. */
    private boolean puedeDecidir;
    private BigDecimal subtotal;
    private BigDecimal igv;
    private BigDecimal total;
    private String moneda;
    /** N.º de la OC de la minera, solo si esta cotización ya tiene una. */
    private String numeroOcCliente;
    /** Motivo exigido al anular. Solo cuando el estado es ANULADA. */
    private String motivoAnulacion;
    /** Orden activa de esta cotización. Nula si todavía no existe. */
    private OrdenCompraPortal ordenCompra;
    private List<Linea> lineas;

    /** Solo número, nombre del estado y fecha. Sin observaciones ni seguimiento. */
    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class OrdenCompraPortal {
        private String numero;
        private String estado;
        private LocalDate fecha;
    }

    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class Linea {
        private String descripcion;
        private BigDecimal cantidad;
        private String unidad;
        private BigDecimal precioUnitario;
        private BigDecimal importe;
    }
}
