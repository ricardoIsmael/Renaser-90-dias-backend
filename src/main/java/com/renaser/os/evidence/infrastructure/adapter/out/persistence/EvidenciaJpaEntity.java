package com.renaser.os.evidence.infrastructure.adapter.out.persistence;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/**
 * Dueña real de la tabla {@code evidencias} (a diferencia del INSERT nativo que
 * {@code rocks} usaba antes de que este módulo existiera — RK-2, cerrado). Los tres
 * campos de destino son nullable a propósito: el arco exclusivo (CHECK
 * {@code evidencia_un_destino}) se aplica en el dominio vía
 * {@code evidence.api.DestinoEvidencia} (sealed interface) y en la base vía el CHECK
 * — esta entidad solo espeja la forma física de la columna.
 */
@Entity
@Table(name = "evidencias", schema = "renaser")
@Data
@NoArgsConstructor
@AllArgsConstructor
public class EvidenciaJpaEntity implements Persistable<UUID> {

    @Id
    private UUID id;

    private UUID participanteId;

    private UUID registroHabitoId;

    private UUID rocaDiariaId;

    private UUID registroEspirituId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private TipoEvidenciaJpa tipo;

    private String bucket;

    private String rutaStorage;

    private String contenidoTexto;

    private Instant timestampExif;

    private Instant subidaEn;

    private Double gpsLat;

    private Double gpsLng;

    private boolean esPrincipal;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private EstadoValidacionJpa estadoValidacion;

    private String notasValidacion;

    private Short intentosIa;

    private boolean penalizacionAplicada;

    private boolean publicadaEnMuro;

    private Instant creadoEn;

    /**
     * Solo en memoria, nunca en la base (foco 10, E-711): {@code true} cuando esta fila se esta CREANDO ({@code guardarNuevo} del adaptador).
     * Por defecto {@code false}, que es lo de siempre. Con el id puesto por la aplicacion y sin {@code @Version}, Spring Data decide que la
     * entidad no es nueva y hace {@code merge} (un SELECT y el INSERT); con esto el alta es un {@code persist} (solo el INSERT). Mismo
     * patron que {@code UserJpaEntity} (E-365).
     */
    @Transient
    private boolean nueva;

    @Override
    public boolean isNew() {
        return nueva;
    }
}
