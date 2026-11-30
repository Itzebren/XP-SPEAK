package com.xpspeak.app.feature.games.data.voz

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cuándo se da por terminada la frase que el usuario repite. */
class FinDeFraseTest {
    private val frase = "I like to play soccer"

    @Test
    fun `frase completa y una pausa corta, se califica ya`() {
        assertTrue(FinDeFrase.termino(frase, "I like to play soccer", msSinCambio = 650, msSinVoz = 500))
    }

    @Test
    fun `a media frase no se corta aunque el usuario se quede callado`() {
        assertFalse(FinDeFrase.termino(frase, "I like", msSinCambio = 2000, msSinVoz = 2000))
        assertFalse(FinDeFrase.termino(frase, "", msSinCambio = 2000, msSinVoz = 2000))
    }

    @Test
    fun `si sigue hablando no se corta aunque ya se oyeran todas las palabras`() {
        assertFalse(FinDeFrase.termino(frase, "I like I like to", msSinCambio = 700, msSinVoz = 100))
    }

    @Test
    fun `con la ultima palabra distinta se espera un poco mas`() {
        assertFalse(FinDeFrase.termino(frase, "I like to play soccers", msSinCambio = 700, msSinVoz = 600))
        assertTrue(FinDeFrase.termino(frase, "I like to play soccers", msSinCambio = 1300, msSinVoz = 1200))
    }

    @Test
    fun `no importan mayusculas, puntuacion ni numeros en cifras`() {
        assertTrue(FinDeFrase.termino("I have seven cats.", "i have 7 cats", msSinCambio = 650, msSinVoz = 500))
    }

    @Test
    fun `recien oida la ultima palabra todavia no se cierra`() {
        assertFalse(FinDeFrase.termino(frase, "I like to play soccer", msSinCambio = 200, msSinVoz = 400))
    }
}
