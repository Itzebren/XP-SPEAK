package com.xpspeak.app.feature.games.data.voz

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** El audio captado antes de que Azure esté listo no se pierde. */
class MemoriaVozTest {
    private fun bloque(n: Int) = ByteArray(4) { n.toByte() }

    @Test
    fun `lo captado antes de conectar se entrega desde el principio y luego lo que va llegando`() = runBlocking<Unit> {
        val memoria = MemoriaVoz()
        memoria.agregar(bloque(1))
        memoria.agregar(bloque(2))
        val recibidos = mutableListOf<Int>()
        val envio = async { memoria.enviar { recibidos += it[0].toInt() } }
        delay(60)
        memoria.agregar(bloque(3))
        delay(60)
        memoria.cerrar()
        envio.await()
        assertEquals(listOf(1, 2, 3), recibidos)
    }

    @Test
    fun `un segundo envio repite todo el audio para reintentar sin pedir la frase otra vez`() = runBlocking<Unit> {
        val memoria = MemoriaVoz()
        (1..3).forEach { memoria.agregar(bloque(it)) }
        memoria.cerrar()
        val primero = mutableListOf<Int>()
        val segundo = mutableListOf<Int>()
        memoria.enviar { primero += it[0].toInt() }
        memoria.enviar { segundo += it[0].toInt() }
        assertEquals(primero, segundo)
        assertEquals(3, segundo.size)
    }

    @Test
    fun `cerrada ya no acepta audio y si el destino falla se deja de enviar`() = runBlocking<Unit> {
        val memoria = MemoriaVoz()
        assertTrue(memoria.agregar(bloque(1)))
        var llamadas = 0
        memoria.enviar { llamadas++; error("stream cerrado") }
        assertEquals(1, llamadas)
        memoria.cerrar()
        assertFalse(memoria.agregar(bloque(2)))
    }
}
