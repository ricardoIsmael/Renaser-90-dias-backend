package com.renaser.os.moderacion.domain.model;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deja un texto en palabras comparables para el filtro de lenguaje no permitido (spec 061, FR-033): sin mayúsculas, sin tildes, sin signos metidos en la
 * palabra («pu-ta», «p.u.t.a») y con las letras repetidas juntadas en una («puuuta»). La comparación es de <b>palabra completa</b>: «análisis» no se frena
 * por llevar adentro letras de una palabra de la lista.
 */
public final class NormalizadorDeTexto {

    /** Lo que separa una palabra de otra. El guion, el punto, el guion bajo y el asterisco NO separan: se usan para disfrazar una palabra. */
    private static final Pattern SEPARADORES = Pattern.compile("[\\s,;:!?¡¿()\"'/\\\\|<>\\[\\]{}]+");
    private static final Pattern DISFRAZ = Pattern.compile("[-._*]");
    private static final Pattern MARCAS = Pattern.compile("\\p{M}+");
    private static final Pattern REPETIDAS = Pattern.compile("(\\p{L})\\1+");

    private NormalizadorDeTexto() {
    }

    /** Las palabras del texto, ya normalizadas. Vacío si el texto es nulo o está en blanco. */
    public static List<String> palabrasDe(String texto) {
        List<String> palabras = new ArrayList<>();
        if (texto == null || texto.isBlank()) {
            return palabras;
        }
        for (String trozo : SEPARADORES.split(texto)) {
            String palabra = normalizada(trozo);
            if (!palabra.isEmpty()) {
                palabras.add(palabra);
            }
        }
        return palabras;
    }

    /** Una palabra de la lista de no permitidas, en la misma forma en que se comparan las del texto. */
    public static String normalizada(String palabra) {
        String sinTildes = MARCAS.matcher(Normalizer.normalize(palabra, Normalizer.Form.NFD)).replaceAll("");
        String sinDisfraz = DISFRAZ.matcher(sinTildes.toLowerCase(Locale.ROOT)).replaceAll("");
        return REPETIDAS.matcher(sinDisfraz).replaceAll("$1");
    }

    /** Si alguna palabra del texto está en el conjunto (que ya viene normalizado). */
    public static boolean contieneAlguna(String texto, Set<String> palabrasNormalizadas) {
        return palabrasDe(texto).stream().anyMatch(palabrasNormalizadas::contains);
    }
}
