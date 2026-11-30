#!/usr/bin/env python3
"""Compara los resultados del banco de Eco Vocal con lo esperado y los imprime."""
import os, re, sys

carpeta = sys.argv[1]
esperado = dict(l.rstrip("\n").split("\t") for l in open(os.path.join(carpeta, "esperado.tsv")))
mal = total = 0
for linea in open(os.path.join(carpeta, "resultados.tsv")):
    archivo, ms, texto = linea.rstrip("\n").split("\t", 2)
    espera = esperado.get(archivo, "?")
    legible, acierto = "legible=true" in texto, "acierto=true" in texto
    obtuvo = "error" if texto.startswith(("ERROR", "TIMEOUT")) else "repetir" if not legible else "acierto" if acierto else "fallo"
    ok = espera == obtuvo or (espera == "cualquiera" and obtuvo in ("acierto", "fallo")) or (espera == "no_acierto" and obtuvo in ("fallo", "repetir"))
    total += 1
    mal += not ok
    print(f"{'✓' if ok else '✗'} {archivo[:-4]:30} {ms:>8}  esperado={espera:8} obtuvo={obtuvo:8} {texto}")
print(f"\n{total - mal}/{total} como se esperaba")
sys.exit(1 if mal else 0)
