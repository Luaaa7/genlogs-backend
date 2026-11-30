package com.genlogs.app.model;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

/** Pedido que el cliente envía desde el portal. id_cotizacion se llena al convertirla. */
@Entity
@Table(name = "solicitud_cotizacion")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(callSuper = false)
public class SolicitudCotizacion extends Auditable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id_solicitud")
    private Long idSolicitud;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_cliente", nullable = false)
    private Cliente cliente;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "id_usuario", nullable = false)
    private Usuario usuario;

    /** Vacío hasta que el equipo interno la convierta en cotización. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_cotizacion")
    private Cotizacion cotizacion;

    /** Formato SOL-AAAA-n, como ck_solicitud_cotizacion_codigo. */
    @Column(name = "codigo_solicitud", nullable = false, unique = true, length = 20)
    private String codigoSolicitud;

    @Column(name = "asunto", nullable = false, length = 150)
    private String asunto;

    @Column(name = "descripcion", nullable = false, columnDefinition = "TEXT")
    private String descripcion;

    /** PENDIENTE, EN_REVISION, EN_ESPERA_TERCERO, COTIZADA, RECHAZADA o CANCELADA. */
    @Column(name = "estado_solicitud", nullable = false, length = 20)
    @Builder.Default
    private String estadoSolicitud = "PENDIENTE";

    /** COMUN, IMPORTADO o ESPECIAL (RF-84). Define el plazo interno. */
    @Column(name = "tipo_plazo", nullable = false, length = 12)
    @Builder.Default
    private String tipoPlazo = "COMUN";

    /** Cierre del último día hábil del plazo. Solo lo ve el equipo interno (D-14). */
    @Column(name = "fecha_limite_interna")
    private LocalDateTime fechaLimiteInterna;

    @Column(name = "pausada_desde")
    private LocalDateTime pausadaDesde;

    @Column(name = "motivo_pausa", length = 40)
    private String motivoPausa;

    @Column(name = "fecha_estimada_tercero")
    private LocalDate fechaEstimadaTercero;

    @Column(name = "reclasificaciones", nullable = false)
    @Builder.Default
    private Short reclasificaciones = 0;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "id_usuario_asignado")
    private Usuario usuarioAsignado;

    /** Categoría interna al marcarla no cotizable. El portal no la muestra. */
    @Column(name = "motivo_no_cotizable", length = 30)
    private String motivoNoCotizable;

    /** Texto que ve el cliente cuando la solicitud queda RECHAZADA por no poder cotizarse. */
    @Column(name = "mensaje_cliente", length = 500)
    private String mensajeCliente;

    @OneToMany(mappedBy = "solicitud", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    @ToString.Exclude
    @EqualsAndHashCode.Exclude
    private List<SolicitudItem> items = new ArrayList<>();

    public void agregarItem(SolicitudItem item) {
        item.setSolicitud(this);
        items.add(item);
    }
}
