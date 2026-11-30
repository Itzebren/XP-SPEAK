package com.xpspeak.app.feature.games.data.voz

import kotlinx.coroutines.delay

/**
 * Lo que el micrófono lleva captado en un intento, en memoria (nunca en disco, RN-04; se
 * descarta al terminar el intento). El micrófono empieza a grabar aquí en cuanto el usuario
 * toca el botón, antes de tener el token y la conexión con Azure: quien empezaba a hablar de
 * inmediato perdía la primera palabra («Good morning» llegaba como «Morning», con 18 puntos).
 * También permite reintentar con Azure sin pedirle al usuario que repita la frase.
 */
class MemoriaVoz {
    private val bloques = ArrayList<ByteArray>()
    private var bytes = 0

    /** El micrófono ya se cerró: no llegará más audio. */
    @Volatile var cerrada = false
        private set

    /** @return false si ya no cabe más (el intento duró demasiado) y hay que cerrar el micrófono. */
    fun agregar(bloque: ByteArray): Boolean = synchronized(bloques) {
        if (cerrada || bytes + bloque.size > BYTES_MAXIMOS) return false
        bloques += bloque
        bytes += bloque.size
        true
    }

    fun cerrar() {
        cerrada = true
    }

    private fun bloque(i: Int): ByteArray? = synchronized(bloques) { bloques.getOrNull(i) }

    /**
     * Entrega a [escribir] todo lo captado desde el principio y sigue con lo que vaya llegando,
     * hasta que se cierre el micrófono (entonces termina) o [escribir] falle.
     */
    suspend fun enviar(escribir: (ByteArray) -> Unit) {
        var i = 0
        while (true) {
            val siguiente = bloque(i)
            when {
                siguiente != null -> {
                    if (runCatching { escribir(siguiente) }.isFailure) return
                    i++
                }
                cerrada -> return
                else -> delay(ESPERA_MS)
            }
        }
    }

    private companion object {
        /** 45 s de PCM de 16 kHz y 16 bits: de sobra para una frase. */
        const val BYTES_MAXIMOS = 45 * 32_000
        const val ESPERA_MS = 15L
    }
}
