package com.renaser.os.moderacion.application.services;

import com.renaser.os.moderacion.application.ports.in.BandejaDeDenunciasUseCase;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.CasoDeDenuncia;
import com.renaser.os.moderacion.application.ports.out.DenunciasPort.FiltroDeBandeja;
import com.renaser.os.moderacion.domain.model.TipoDeObjetoDenunciado;
import com.renaser.os.shared.application.ports.out.AlmacenamientoPort;
import com.renaser.os.shared.domain.Clock;
import com.renaser.os.shared.domain.UserId;
import com.renaser.os.users.api.UserSummary;
import com.renaser.os.users.api.UserSummaryFinder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.UUID;

/**
 * La bandeja «Denuncias» (spec 061, FR-015 a FR-017). <b>Nada de lo que devuelve dice quién denunció</b>: ni el id ni el nombre; el contexto de un mensaje viaja sin
 * emisores; solo se ve la persona denunciada. El caso de quien mira (como denunciado o como denunciante) no aparece en su bandeja y, si lo pide, es 404.
 */
@Service
class BandejaDeDenunciasService implements BandejaDeDenunciasUseCase {

    static final int TAMANO_DE_PAGINA = 30;
    private static final int LARGO_DEL_EXTRACTO = 140;
    private static final Duration VALIDEZ_DE_LA_FOTO = Duration.ofMinutes(15);

    private final DenunciasPort denuncias;
    private final GuardiaDeDenuncias guardia;
    private final UserSummaryFinder usuarios;
    private final AlmacenamientoPort almacenamiento;
    private final Clock clock;

    BandejaDeDenunciasService(DenunciasPort denuncias, GuardiaDeDenuncias guardia, UserSummaryFinder usuarios,
                              AlmacenamientoPort almacenamiento, Clock clock) {
        this.denuncias = denuncias;
        this.guardia = guardia;
        this.usuarios = usuarios;
        this.almacenamiento = almacenamiento;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ResumenDeDenuncia> listar(UserId actor, boolean soloAbiertas, String formacion, int pagina) {
        guardia.exigirQuienAtiende(actor);
        if (pagina < 0) {
            throw new IllegalArgumentException("page no puede ser negativa");
        }
        List<CasoDeDenuncia> casos = denuncias.bandeja(new FiltroDeBandeja(soloAbiertas, formacion), actor, pagina, TAMANO_DE_PAGINA);
        Map<UserId, UserSummary> autores = usuarios.findByIds(casos.stream().map(CasoDeDenuncia::autorDelObjetivo).filter(java.util.Objects::nonNull)
                .distinct().toList());
        Instant ahora = clock.now();
        return casos.stream().map(caso -> resumen(caso, autores.get(caso.autorDelObjetivo()), ahora)).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public DetalleDeDenuncia ver(UserId actor, UUID denunciaId) {
        guardia.exigirQuienAtiende(actor);
        CasoDeDenuncia caso = denuncias.porId(denunciaId).filter(c -> !guardia.esDelPropio(actor, c))
                .orElseThrow(() -> new NoSuchElementException("No existe esa denuncia."));
        UserSummary autor = caso.autorDelObjetivo() == null ? null : usuarios.findById(caso.autorDelObjetivo()).orElse(null);
        List<String> detalles = detallesQueSePuedenMostrar(caso);
        return new DetalleDeDenuncia(resumen(caso, autor, clock.now()), caso.copiaTexto(), urlDeLaFoto(caso), caso.copiaContexto(), detalles,
                denuncias.tieneDenuncianteMarcado(denunciaId), caso.resueltaEn());
    }

    /**
     * Lo que escribió quien denunció. En un caso de mensaje con UNA sola persona denunciante el texto se omite: en un 1 a 1 esa persona es el único otro
     * participante y su texto, junto a la copia del chat, la delataría (SC-002); con dos o más personas el texto no se puede atribuir a nadie. Va ordenado
     * para que su posición no cuente cuándo se escribió.
     */
    private List<String> detallesQueSePuedenMostrar(CasoDeDenuncia caso) {
        if (caso.tipo() == TipoDeObjetoDenunciado.MENSAJE && caso.personas() <= 1) {
            return List.of();
        }
        return denuncias.detallesDe(caso.id()).stream().sorted(Comparator.naturalOrder()).toList();
    }

    private ResumenDeDenuncia resumen(CasoDeDenuncia caso, UserSummary autor, Instant ahora) {
        boolean abierta = "ABIERTA".equals(caso.estado());
        return new ResumenDeDenuncia(caso.id(), caso.tipo(), caso.formacion(), caso.prioridad(), caso.estado(), caso.accion(),
                caso.personas(), denuncias.motivosConCantidad(caso.id()), extracto(caso.copiaTexto()), caso.creadaEn(), caso.venceEn(),
                abierta && ahora.isAfter(caso.venceEn()), caso.ocultadaSola(), denunciado(autor));
    }

    private static Denunciado denunciado(UserSummary autor) {
        return autor == null ? null : new Denunciado(autor.id().value(), autor.fullName(), autor.avatarUrl(), autor.role().name());
    }

    private String urlDeLaFoto(CasoDeDenuncia caso) {
        return caso.copiaMediaRuta() == null ? null : almacenamiento.firmarLectura(caso.copiaMediaRuta(), VALIDEZ_DE_LA_FOTO).toString();
    }

    private static String extracto(String texto) {
        if (texto == null || texto.isBlank()) {
            return null;
        }
        String renglon = texto.strip().replaceAll("\\s+", " ");
        return renglon.length() <= LARGO_DEL_EXTRACTO ? renglon : renglon.substring(0, LARGO_DEL_EXTRACTO).stripTrailing() + "…";
    }
}
