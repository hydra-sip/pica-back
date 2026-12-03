package com.hydra.pica.plataforma_pica.partido.domain;

import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/**
 * Qué pasa si un partido termina empatado, según la disciplina del torneo (PICA-495). La disciplina es texto libre
 * (HU-201), así que se mira cómo empieza, sin tildes ni mayúsculas.
 *
 * <ul>
 * <li>{@link #PENALES}: el fútbol. En la llave el empate se define por penales.</li>
 * <li>{@link #SIN_EMPATE}: tenis, pádel, vóley y básquet. Se juegan por sets o con alargue: un partido no puede
 * terminar empatado, ni en la fase de grupos ni en la llave.</li>
 * <li>{@link #DESEMPATE}: el resto, como el ajedrez o una disciplina escrita a mano. En la llave el empate se define
 * con un desempate (partidas rápidas, muerte súbita...), que se carga igual que los penales.</li>
 * </ul>
 *
 * En la fase de grupos (CR-02), con PENALES y DESEMPATE se puede empatar y no hay definición.
 */
public enum DefinicionEmpate {
    PENALES,
    DESEMPATE,
    SIN_EMPATE;

    private static final List<String> SIN_EMPATE_PREFIJOS = List.of("tenis", "padel", "voley", "volei", "basquet",
            "basket");

    public static DefinicionEmpate de(String disciplina) {
        String d = normalizar(disciplina);
        if (d.startsWith("futbol") || d.startsWith("futsal")) {
            return PENALES;
        }
        if (SIN_EMPATE_PREFIJOS.stream().anyMatch(d::startsWith)) {
            return SIN_EMPATE;
        }
        return DESEMPATE;
    }

    /** Cómo se nombra en los mensajes: «penales» o «desempate». */
    public String nombre() {
        return this == PENALES ? "penales" : "desempate";
    }

    private static String normalizar(String texto) {
        if (texto == null) {
            return "";
        }
        return Normalizer.normalize(texto, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .trim();
    }
}
