package com.xpspeak.app.feature.games.data.voz

import com.microsoft.cognitiveservices.speech.PronunciationAssessmentConfig
import com.microsoft.cognitiveservices.speech.PronunciationAssessmentGradingSystem
import com.microsoft.cognitiveservices.speech.PronunciationAssessmentGranularity
import com.microsoft.cognitiveservices.speech.PropertyId
import com.microsoft.cognitiveservices.speech.ResultReason
import com.microsoft.cognitiveservices.speech.SpeechConfig
import com.microsoft.cognitiveservices.speech.SpeechRecognizer
import com.microsoft.cognitiveservices.speech.audio.AudioConfig
import com.microsoft.cognitiveservices.speech.audio.AudioStreamFormat
import com.microsoft.cognitiveservices.speech.audio.PushAudioInputStream
import com.xpspeak.app.feature.games.data.TokenVozDto
import com.xpspeak.app.feature.games.domain.EvaluacionVoz
import com.xpspeak.app.feature.voice.data.MedidorVoz
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.concurrent.ExecutionException
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Azure AI Speech – Pronunciation Assessment (§5.1, PDF §1.2) de una frase de
 * referencia: Eco Vocal, Práctica de pronunciación y las frases de una lección.
 * El micrófono se lee con [MicrofonoPcm] y se transmite a Azure en streaming con el
 * token temporal del backend; no se graba ningún archivo (RN-04). Leer el micrófono
 * en la app (y no dejárselo al SDK) permite mostrar el volumen mientras se habla y
 * cerrar el stream en cuanto el usuario toca «Listo»: Azure califica al instante lo
 * que ya tiene en vez de esperar la pausa de silencio.
 *
 * El micrófono graba desde el primer instante en una [MemoriaVoz], mientras se consigue el
 * token y se conecta con Azure, que recibe el audio desde el principio aunque llegue tarde.
 */
class EvaluadorAzure @Inject constructor() {

    /** Error de Azure que no es "no se entendió" (red, token vencido…): se usa el respaldo. */
    class FalloAzure(mensaje: String) : Exception(mensaje)

    private companion object {
        /** Conexiones con Azure por intento del usuario (la segunda, con un token nuevo). */
        const val CONEXIONES = 2
    }

    suspend fun evaluar(
        referencia: String,
        token: TokenVozDto,
        medida: String = "voz.eco_vocal",
        sesion: SesionEscucha = SesionEscucha {},
        /** Solo pruebas: audio grabado en lugar del micrófono. */
        fuente: FuentePcm? = null
    ): EvaluacionVoz = evaluar(referencia, { token }, medida, sesion, fuente)

    /**
     * @param token da el token de Azure para la conexión número `intento` (0 la primera; en la
     *   siguiente debe ser uno nuevo) o null si no hay: entonces falla con [FalloAzure].
     */
    suspend fun evaluar(
        referencia: String,
        token: suspend (intento: Int) -> TokenVozDto?,
        medida: String = "voz.eco_vocal",
        sesion: SesionEscucha = SesionEscucha {},
        fuente: FuentePcm? = null
    ): EvaluacionVoz = withContext(Dispatchers.IO) {
        val memoria = MemoriaVoz()
        val microfono = MicrofonoPcm(null, sesion, fuente, memoria = memoria)
        try {
            microfono.abrir()
            sesion.alTerminar = microfono::cerrar
            coroutineScope {
                val captura = launch { microfono.transmitir() }
                sesion.escuchando()
                try {
                    var fallo: FalloAzure? = null
                    for (intento in 0 until CONEXIONES) {
                        val vigente = token(intento) ?: throw fallo ?: FalloAzure("Sin token de Azure")
                        try {
                            return@coroutineScope reconocer(referencia, vigente, medida, sesion, memoria, microfono)
                        } catch (error: FalloAzure) {
                            fallo = error
                        }
                    }
                    throw fallo ?: FalloAzure("Azure no respondió")
                } finally {
                    microfono.cerrar()
                    captura.cancel()
                }
            }
        } finally {
            microfono.cerrar()
        }
    }

    /** Una conexión con Azure: le manda lo captado desde el principio y espera la calificación. */
    private suspend fun reconocer(
        referencia: String,
        token: TokenVozDto,
        medida: String,
        sesion: SesionEscucha,
        memoria: MemoriaVoz,
        microfono: MicrofonoPcm
    ): EvaluacionVoz {
        // Azure espera una pausa larga; si la frase ya se oyó completa, FinDeFrase cierra antes.
        val pausaMs = FinDeFrase.PAUSA_MAXIMA_MS
        val config = SpeechConfig.fromAuthorizationToken(token.token, token.region).apply {
            speechRecognitionLanguage = "en-US"
            // Con los tiempos de fábrica Azure se rinde si el usuario tarda en empezar. Eran 15 s,
            // pero quien no decía nada esperaba todo ese tiempo viendo la pantalla sin respuesta.
            setProperty(PropertyId.SpeechServiceConnection_InitialSilenceTimeoutMs, "10000")
            setProperty(PropertyId.SpeechServiceConnection_EndSilenceTimeoutMs, pausaMs.toString())
            setProperty(PropertyId.Speech_SegmentationSilenceTimeoutMs, pausaMs.toString())
        }
        val formato = AudioStreamFormat.getWaveFormatPCM(MicrofonoPcm.FRECUENCIA_HZ.toLong(), 16, 1)
        val flujo = PushAudioInputStream.create(formato)
        val audio = AudioConfig.fromStreamInput(flujo)
        val reconocedor = SpeechRecognizer(config, audio)
        val medidor = MedidorVoz(reconocedor, medida, pausaMs)
        val evaluacion = PronunciationAssessmentConfig(
            referencia,
            PronunciationAssessmentGradingSystem.HundredMark,
            PronunciationAssessmentGranularity.Phoneme,
            true // miscue: marca palabras omitidas o de más
        )
        // Qué sonido se oyó en lugar de cada sonido esperado (AnalisisFonemas).
        evaluacion.setPhonemeAlphabet("IPA")
        evaluacion.setNBestPhonemeCount(5)
        // Entonación, ritmo y pausas (ProsodyScore y avisos por palabra) para la retroalimentación.
        evaluacion.enableProsodyAssessment()
        // Lo que va entendiendo y cuándo detecta voz: la pantalla lo muestra al momento.
        val oido = AtomicReference("")
        val ultimoCambio = AtomicLong(System.nanoTime())
        reconocedor.recognizing.addEventListener { _, evento ->
            val texto = evento.result.text.orEmpty()
            if (oido.getAndSet(texto) != texto) ultimoCambio.set(System.nanoTime())
            sesion.oyendo(texto)
        }
        reconocedor.speechStartDetected.addEventListener { _, _ -> sesion.vozDetectada() }
        reconocedor.speechEndDetected.addEventListener { _, _ -> sesion.calificando() }
        try {
            evaluacion.applyTo(reconocedor)
            return coroutineScope {
                // Al cerrarse el micrófono se acaba la memoria y se cierra el stream: Azure califica ya.
                val envio = launch {
                    memoria.enviar(flujo::write)
                    runCatching { flujo.close() }
                }
                val vigia = launch {
                    while (isActive) {
                        delay(100)
                        val msSinCambio = (System.nanoTime() - ultimoCambio.get()) / 1_000_000
                        if (FinDeFrase.termino(referencia, oido.get(), msSinCambio, microfono.msSinVoz)) {
                            sesion.calificando()
                            microfono.cerrar()
                            break
                        }
                    }
                }
                val futuro = reconocedor.recognizeOnceAsync()
                val resultado = try {
                    suspendCancellableCoroutine { continuacion ->
                        continuacion.invokeOnCancellation { runCatching { futuro.cancel(true) } }
                        try {
                            continuacion.resume(futuro.get())
                        } catch (error: ExecutionException) {
                            continuacion.resumeWithException(FalloAzure(error.cause?.message ?: "Azure no respondió"))
                        }
                    }
                } finally {
                    envio.cancel()
                    vigia.cancel()
                }
                resultado.use {
                    when (it.reason) {
                        ResultReason.RecognizedSpeech -> ConversorAzure.convertir(it, referencia)
                            .copy(vozBaja = microfono.vozBaja).also { _ -> medidor.registrar(it) }
                        // Silencio o ruido: "no fue legible", se pide repetir (CU-05 A1).
                        ResultReason.NoMatch -> ConversorAzure.noLegible(referencia).copy(vozBaja = microfono.vozBaja)
                        else -> throw FalloAzure("Azure canceló el reconocimiento (${it.reason})")
                    }
                }
            }
        } finally {
            evaluacion.close()
            reconocedor.close()
            audio.close()
            flujo.close()
            formato.close()
            config.close()
        }
    }
}
