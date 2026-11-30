#!/usr/bin/env python3
"""Genera los audios de prueba de Eco Vocal (PCM 16 kHz mono) con las voces de macOS.

Cada caso imita algo que pasa con un usuario real: tarda en empezar, duda a media frase, habla
bajito, hay ruido, tose antes de hablar, no dice nada… Uso: generar_casos.py <carpeta de salida>
Escribe <caso>.pcm y casos.tsv (archivo, frase de referencia) y esperado.tsv (qué debe pasar).
"""
import array, os, random, subprocess, sys, tempfile, wave

HZ = 16000
NATIVA, MEXICANA = "Samantha", "Paulina"
_cache = {}

def voz(texto, quien=NATIVA, ganancia=1.0):
    clave = (texto, quien)
    if clave not in _cache:
        with tempfile.TemporaryDirectory() as tmp:
            aiff, wav = os.path.join(tmp, "a.aiff"), os.path.join(tmp, "a.wav")
            subprocess.run(["say", "-v", quien, "-o", aiff, texto], check=True)
            subprocess.run(["afconvert", "-f", "WAVE", "-d", f"LEI16@{HZ}", "-c", "1", aiff, wav], check=True)
            with wave.open(wav) as w:
                _cache[clave] = array.array("h", w.readframes(w.getnframes()))
    return [m * ganancia for m in _cache[clave]]

def silencio(segundos):
    return [0.0] * int(segundos * HZ)

def ruido(segundos, amplitud, semilla=1):
    r = random.Random(semilla)
    return [r.uniform(-amplitud, amplitud) for _ in range(int(segundos * HZ))]

def palabra_por_palabra(texto, pausa, quien=NATIVA):
    salida = []
    for palabra in texto.split():
        salida += voz(palabra, quien) + silencio(pausa)
    return salida

def guardar(carpeta, nombre, muestras, fondo=12):
    r = random.Random(3)
    datos = array.array("h", (max(-32768, min(32767, int(m + r.uniform(-fondo, fondo)))) for m in muestras))
    with open(os.path.join(carpeta, nombre + ".pcm"), "wb") as f:
        f.write(datos.tobytes())

CORTA, MEDIA, LARGA = "Good morning", "I like to play soccer", "My brother works in a big hospital near the park"
UNA = "Apple"

def casos():
    # (nombre, frase de referencia, audio, qué se espera: acierto | fallo | repetir | no_acierto | cualquiera)
    for etiqueta, frase in (("una", UNA), ("corta", CORTA), ("media", MEDIA), ("larga", LARGA)):
        yield f"{etiqueta}_limpia", frase, silencio(0.6) + voz(frase), "acierto"
        yield f"{etiqueta}_tarda_6s", frase, silencio(6) + voz(frase), "acierto"
        yield f"{etiqueta}_bajita", frase, silencio(0.6) + voz(frase, ganancia=0.03), "acierto"
        yield f"{etiqueta}_fuerte", frase, silencio(0.6) + voz(frase, ganancia=3.0), "acierto"
        yield f"{etiqueta}_golpe_antes", frase, silencio(0.4) + ruido(0.15, 9000) + silencio(1.5) + voz(frase), "acierto"
        yield f"{etiqueta}_ruido_fondo", frase, [a + b for a, b in zip(silencio(0.6) + voz(frase), ruido(30, 500, 5))], "acierto"
        yield f"{etiqueta}_sin_silencio_inicial", frase, voz(frase), "acierto"
    for etiqueta, frase in (("media", MEDIA), ("larga", LARGA)):
        mitad = len(frase.split()) // 2
        a, b = " ".join(frase.split()[:mitad]), " ".join(frase.split()[mitad:])
        yield f"{etiqueta}_duda_1s", frase, silencio(0.6) + voz(a) + silencio(1.0) + voz(b), "acierto"
        yield f"{etiqueta}_duda_2s", frase, silencio(0.6) + voz(a) + silencio(2.0) + voz(b), "acierto"
        yield f"{etiqueta}_palabra_por_palabra", frase, silencio(0.6) + palabra_por_palabra(frase, 0.5), "acierto"
        yield f"{etiqueta}_muletilla", frase, silencio(0.6) + voz("um") + silencio(0.7) + voz(frase), "acierto"
        yield f"{etiqueta}_se_corrige", frase, silencio(0.6) + voz(a) + silencio(0.8) + voz(frase), "acierto"
        yield f"{etiqueta}_acento", frase, silencio(0.6) + voz(frase, MEXICANA), "cualquiera"
    yield "media_otra_frase", MEDIA, silencio(0.6) + voz("The weather is nice today"), "no_acierto"
    yield "media_a_medias", MEDIA, silencio(0.6) + voz("I like to"), "fallo"
    yield "media_en_espanol", MEDIA, silencio(0.6) + voz("Me gusta jugar futbol", MEXICANA), "fallo"
    yield "nada_silencio", MEDIA, silencio(4), "repetir"
    yield "nada_ruido", MEDIA, ruido(6, 700, 9), "repetir"
    yield "nada_golpes", MEDIA, silencio(1) + ruido(0.2, 12000) + silencio(1.5) + ruido(0.1, 9000) + silencio(3), "repetir"
    yield "una_nada_golpe", UNA, silencio(1) + ruido(0.2, 12000) + silencio(4), "repetir"

if __name__ == "__main__":
    carpeta = sys.argv[1]
    os.makedirs(carpeta, exist_ok=True)
    with open(os.path.join(carpeta, "casos.tsv"), "w") as tsv, open(os.path.join(carpeta, "esperado.tsv"), "w") as esperado:
        for nombre, frase, audio, espera in casos():
            guardar(carpeta, nombre, audio)
            tsv.write(f"{nombre}.pcm\t{frase}\n")
            esperado.write(f"{nombre}.pcm\t{espera}\n")
