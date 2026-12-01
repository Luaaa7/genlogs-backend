package com.genlogs.app.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.genlogs.app.model.OrdenCompra;

public interface OrdenCompraRepository extends JpaRepository<OrdenCompra, Long> {
    Optional<OrdenCompra> findByNumeroOrdenCompra(String numeroOrdenCompra);

    boolean existsByCotizacion_IdCotizacionAndStatus(Long idCotizacion, String status);

    Optional<OrdenCompra> findFirstByCotizacion_IdCotizacionAndStatusOrderByIdOrdenCompraDesc(
            Long idCotizacion, String status);

    @Query("""
            SELECT o.numeroOcCliente FROM OrdenCompra o
             WHERE o.cotizacion.idCotizacion = :id
               AND o.status = 'A'
               AND o.numeroOcCliente IS NOT NULL
             ORDER BY o.idOrdenCompra DESC
            """)
    List<String> numerosOcCliente(@Param("id") Long id);

    /** Orden activa de una cotización, la más reciente primero. No trae el seguimiento. */
    @Query("""
            SELECT o FROM OrdenCompra o
            JOIN FETCH o.estadoOrdenCompra
            WHERE o.cotizacion.idCotizacion = :id
              AND o.status = 'A'
            ORDER BY o.idOrdenCompra DESC
            """)
    List<OrdenCompra> findActivasByCotizacion(@Param("id") Long id);

    @org.springframework.data.jpa.repository.Query("SELECT o.numeroOrdenCompra FROM OrdenCompra o")
    List<String> todosLosNumeros();

    @Query("SELECT oc FROM OrdenCompra oc WHERE oc.cotizacion.cliente.idCliente = :idCliente AND oc.status = 'A' ORDER BY oc.dateCreate DESC, oc.idOrdenCompra DESC")
    List<OrdenCompra> findByCliente(@Param("idCliente") Long idCliente);

    /** Órdenes de compra del periodo (módulo de Reportes): filtro en la BD. */
    List<OrdenCompra> findByStatusAndFechaRecepcionBetweenOrderByFechaRecepcionAsc(
            String status, LocalDate desde, LocalDate hasta);

    // Listado paginado con filtros opcionales ('' y 0 significan "sin filtro").
    @Query(value = "SELECT oc FROM OrdenCompra oc WHERE oc.status = 'A' "
            + "AND (:codigoEstado = '' OR oc.estadoOrdenCompra.codigoEstado = :codigoEstado) "
            + "AND (:idCotizacion = 0L OR oc.cotizacion.idCotizacion = :idCotizacion) "
            + "ORDER BY oc.dateCreate DESC, oc.idOrdenCompra DESC",
            countQuery = "SELECT COUNT(oc) FROM OrdenCompra oc WHERE oc.status = 'A' "
            + "AND (:codigoEstado = '' OR oc.estadoOrdenCompra.codigoEstado = :codigoEstado) "
            + "AND (:idCotizacion = 0L OR oc.cotizacion.idCotizacion = :idCotizacion)")
    Page<OrdenCompra> buscar(@Param("codigoEstado") String codigoEstado,
                             @Param("idCotizacion") long idCotizacion,
                             Pageable pageable);

    // --- Soporte para DashboardController ---

    @Query("SELECT COUNT(oc) FROM OrdenCompra oc WHERE oc.status = 'A' AND oc.estadoOrdenCompra.esFinal = false")
    long countEnProceso();
}