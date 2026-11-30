package com.xpspeak.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.xpspeak.app.feature.games.data.TokenVozDto
import com.xpspeak.app.feature.games.data.voz.EvaluadorAzure
import com.xpspeak.app.feature.games.data.voz.FuentePcm
import com.xpspeak.app.feature.games.domain.Pronunciacion
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Banco de pruebas de la voz de Eco Vocal: pasa audios grabados (PCM de 16 kHz mono) por el
 * mismo camino que el micrófono (ganancia automática → Azure en streaming → calificación) y
 * escribe el resultado de cada uno en logcat con la etiqueta ECO-QA. Lo lanza
 * `scripts/voz/probar-eco-vocal.sh`, que genera los audios, pide el token y lee los resultados;
 * sin sus argumentos la prueba se salta.
 */
@RunWith(AndroidJUnit4::class)
class EcoVocalAudioTest {

    @Test
    fun calificaLosAudiosDeLaCarpeta() = runBlocking<Unit> {
        val argumentos = InstrumentationRegistry.getArguments()
        val token = argumentos.getString("token")
        assumeTrue("Sin token de Azure: se corre con scripts/voz/probar-eco-vocal.sh", token != null)
        val region = argumentos.getString("region") ?: "eastus2"
        val carpeta = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "eco-qa")
        // casos.tsv: archivo.pcm <tab> frase de referencia
        File(carpeta, "casos.tsv").readLines().filter { it.isNotBlank() }.forEach { linea ->
            val (archivo, referencia) = linea.split("\t")
            val inicio = System.currentTimeMillis()
            val resultado = runCatching {
                withTimeoutOrNull(60_000) {
                    EvaluadorAzure().evaluar(referencia, TokenVozDto(token!!, region, 0), "qa", fuente = Grabacion(File(carpeta, archivo)))
                }
            }
            val ms = System.currentTimeMillis() - inicio
            val e = resultado.getOrNull()
            val texto = when {
                resultado.isFailure -> "ERROR ${resultado.exceptionOrNull()}"
                e == null -> "TIMEOUT"
                else -> "puntaje=${e.puntaje} confianza=${e.confianza} legible=${Pronunciacion.esLegible(e)} acierto=${Pronunciacion.esAcierto(e)} " +
                    "oyo=«${e.transcripcion}» palabras=" + e.palabras.joinToString(" ") { "${it.palabra}:${it.puntaje}${it.error?.let { err -> "/${err.take(4)}" } ?: ""}" } +
                    (if (e.palabrasDeMas.isNotEmpty()) " deMas=${e.palabrasDeMas}" else "") +
                    e.palabras.filter { it.sonidos.isNotEmpty() }.joinToString("") { p ->
                        " [${p.palabra}: ${p.sonidos.joinToString("; ")} | ${p.fonemas.joinToString(" ") { f -> "${f.fonema}${f.puntaje}" }}]"
                    }
            }
            Log.i("ECO-QA", "$archivo\t${ms}ms\t$texto")
        }
    }

    /**
     * Lo mismo pero con el micrófono de verdad: `-e frase "..."` y alguien (o `say` en la Mac
     * del emulador) dice la frase mientras corre.
     */
    @Test
    fun calificaDesdeElMicrofono() = runBlocking<Unit> {
        val argumentos = InstrumentationRegistry.getArguments()
        val token = argumentos.getString("token")
        val frase = argumentos.getString("frase")
        assumeTrue("Sin token o frase: es una prueba manual", token != null && frase != null)
        val instrumentacion = InstrumentationRegistry.getInstrumentation()
        instrumentacion.uiAutomation.grantRuntimePermission(instrumentacion.targetContext.packageName, android.Manifest.permission.RECORD_AUDIO)
        val inicio = System.currentTimeMillis()
        val e = try {
            // -e primeroMalo true: la primera conexión usa un token inválido y debe reintentar sola.
            val region = argumentos.getString("region") ?: "eastus2"
            val primeroMalo = argumentos.getString("primeroMalo") == "true"
            EvaluadorAzure().evaluar(frase!!, { intento -> TokenVozDto(if (primeroMalo && intento == 0) "invalido" else token!!, region, 0) }, "qa")
        } catch (error: EvaluadorAzure.FalloAzure) {
            Log.i("ECO-QA", "microfono\t${System.currentTimeMillis() - inicio}ms\tFALLO ${error.message}")
            return@runBlocking
        }
        Log.i("ECO-QA", "microfono\t${System.currentTimeMillis() - inicio}ms\tpuntaje=${e.puntaje} confianza=${e.confianza} legible=${Pronunciacion.esLegible(e)} " +
            "acierto=${Pronunciacion.esAcierto(e)} vozBaja=${e.vozBaja} oyo=«${e.transcripcion}» palabras=" + e.palabras.joinToString(" ") { "${it.palabra}:${it.puntaje}" })
    }

    /**
     * Entrega la grabación a la velocidad de un micrófono (bloques de 50 ms en tiempo real) y,
     * cuando se acaba, sigue con el ruido de fondo de un cuarto callado: un micrófono nunca deja
     * de mandar audio, y es Azure o el evaluador quien decide que la frase terminó.
     */
    private class Grabacion(archivo: File) : FuentePcm {
        private val muestras = ByteBuffer.wrap(archivo.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        private val inicio = System.nanoTime()
        private var entregadas = 0L
        private val ruido = Random(7)

        override fun leer(muestras: ShortArray): Int {
            val debidas = (System.nanoTime() - inicio) / 1_000_000 * 16
            if (entregadas + muestras.size > debidas) Thread.sleep((entregadas + muestras.size - debidas) / 16 + 1)
            val disponibles = minOf(this.muestras.remaining(), muestras.size)
            this.muestras.get(muestras, 0, disponibles)
            for (i in disponibles until muestras.size) muestras[i] = ruido.nextInt(-12, 13).toShort()
            entregadas += muestras.size
            return muestras.size
        }
    }
}
