# Prueba de la grabación completa

Sesión `2026-12-30-02-29-15`: 2 workers, 4 sectores, 268 s, 19,25 bloques/s. Una sola corrida.

## Resultado

**La comprobación pasa 5 de 6.** Bien: mundo, vista del worker, continuidad, decisiones y objetos. Falla inventarios, y solo porque los picos sin usar no llevan durabilidad anotada.

| Coste de grabar | Medido |
|---|---|
| Trabajo extra por tick | 0,16 ms de media, 0,29 ms en el p95, 4,2 ms de máximo |
| Duración de los ticks | 50,00 ms, igual que sin grabar |
| Tamaño por worker | 4,2 a 4,8 MB comprimidos, unos 36 MB sin comprimir |
| Tamaño del servidor | 1 MB comprimido |

Lo que más ocupa son las decisiones (21 a 26 MB por worker sin comprimir). La de carril cambia en ticks seguidos entre «volver» y el tramo, e infla el registro.

## Lo que ya permitió ver: el atasco a fin de carril

Esta corrida gastó unos 28 s más que la anterior en dos estados: `objeto-camino` (5 → 25 s por worker) y `mueve-carril` (6 → 13 s).

- **Dónde:** W1, ticks 3976 a 4338. Pasó 18 s casi quieto en `463.2, 15.7`.
- **Causa (confirmada con la grabación en ese tramo):** al terminar un carril persigue objetos caídos en un sector vecino sin picar (x ≥ 464, z ≥ 16), con bloques en medio. Insiste 100 ticks, 5 s, con cada objeto antes de abandonarlo.
- **No lo causa grabar:** los ticks duran lo mismo y la lógica ya era así.
- **Arreglo propuesto, sin hacer:** no ir a fin de carril a por un objeto cuyo camino recto esté bloqueado; dejarlo para el final del sector.
- **Sin comprobar:** que explique los 28 s completos, y cuánto se ganaría.
