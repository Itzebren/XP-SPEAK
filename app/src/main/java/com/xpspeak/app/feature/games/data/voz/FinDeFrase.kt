package com.xpspeak.app.feature.games.data.voz

import com.xpspeak.app.feature.games.domain.Texto

/**
 * Decide cuándo el usuario terminó de decir la frase que se le pidió (Eco Vocal, Práctica,
 * lecciones). Antes lo decidía solo Azure con una pausa fija de 0.7–1 s: quien dudaba un
 * segundo a media oración se quedaba con media frase calificada y el resto como «omitido».
 *
 * Ahora Azure espera una pausa larga ([PAUSA_MAXIMA_MS]) y aquí se cierra antes si ya se oyó la
 * frase completa: así quien la dice de corrido recibe su resultado rápido y quien duda tiene
 * tiempo de terminar.
 */
object FinDeFrase {
    /** Silencio con el que Azure da la frase por terminada aunque esté incompleta. */
    const val PAUSA_MAXIMA_MS = 2500L
    /** Ya se oyó hasta la última palabra de la frase: basta una pausa corta. */
    const val ESPERA_COMPLETA_MS = 600L
    /** Se oyeron tantas palabras como tiene la frase, pero la última no coincide: se espera algo más. */
    const val ESPERA_PROBABLE_MS = 1200L
    /** El micrófono debe llevar este rato sin voz: no se corta a quien sigue hablando. */
    const val SILENCIO_MS = 350L

    /**
     * @param referencia la frase pedida y [oido] lo que el reconocedor lleva entendido
     * @param msSinCambio tiempo desde que [oido] cambió por última vez
     * @param msSinVoz tiempo desde que el micrófono captó voz por última vez
     */
    fun termino(referencia: String, oido: String, msSinCambio: Long, msSinVoz: Long): Boolean {
        val esperadas = Texto.numerosEnPalabras(Texto.palabras(referencia))
        val dichas = Texto.numerosEnPalabras(Texto.palabras(oido))
        if (esperadas.isEmpty() || dichas.size < esperadas.size || msSinVoz < SILENCIO_MS) return false
        val espera = if (dichas.last() == esperadas.last()) ESPERA_COMPLETA_MS else ESPERA_PROBABLE_MS
        return msSinCambio >= espera
    }
}
