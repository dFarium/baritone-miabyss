# Maldición del Abismo y cómo llegar al depósito

Fecha: 2026-12-24. Lectura del código y la configuración públicos; **nada probado en el juego**. Repositorios de MineInAbyss: `MineInAbyss` (50e175e), `server-config` (5d9752f) y `StaminaClimb` (6dc893b). La configuración puede cambiar con el reinicio de enero.

## La maldición

- **Se activa por cada 10 bloques de subida acumulada.** Bajar resta, sin pasar de cero. Un viaje que sube menos de 10 no la activa.
- Los efectos de poción **se suman**: cada activación alarga la duración que quede.
- Los cambios de sección de DeeperWorld no cuentan como subida.
- Se guarda con el jugador: salir y entrar no pone el contador a cero.

Efectos por activación (`layers.yml`), y lo que daría subir los 147 bloques del área, que son 14 activaciones:

| Capa | Profundidad | Por cada 10 bloques | Al subir 147 (cálculo) |
|---|---|---|---|
| 1 | 0–1510 | Hambre III 5 s | 70 s de hambre |
| 2 | 1510–2580 | Hambre III 6 s; Lentitud II, **Fatiga minera II** y Debilidad II 4 s; Veneno 4 s | Unos 56 s de fatiga y de veneno |
| 3 | 2580–4020 | Hambre IV 8 s; Lentitud II y **Fatiga minera II** 10 s; Debilidad II 8 s | 140 s de fatiga |
| 4 | 4020–5850 | Hambre, Lentitud, **Fatiga** y Debilidad II 12 s; **Wither** 10 s | Hasta 140 s de Wither: **mortal** sin curarse |
| 5 | 5850–7200 | −2 de vida máxima 45 s; varios efectos III 12 s; **Wither II** 10 s | **Mortal** |

- **La Fatiga minera impide el instaminado**: desde la capa 2, el worker no podría picar a ritmo normal hasta que pase.
- Las duraciones son un máximo: parte se consume durante la propia subida.

## Cómo no se puede subir

- **Escalera de mano y enredadera:** no se pueden colocar en las capas 1 a 3 (`blockBlacklist`).
- **Cualquier bloque trepable, aunque se permita, gasta resistencia:** 1 % por tick en movimiento. Alcanza para unos 12 bloques seguidos (cálculo); después el servidor desactiva la escalada y da Lentitud y Debilidad.
- **Columna de burbujas:** cada bloque recorrido quita 2 de aire máximo, de 300. Aguantaría unos 150 bloques, casi justo lo que mide el área; pasado eso, cada bloque hace daño.
- **Rampa o escalones de piedra:** sin restricciones encontradas. No evita la maldición.

## Qué significa para el depósito

Un depósito fijo, **arriba o abajo, obliga a subir**: desde arriba, a la ida; desde el fondo, a la vuelta.

| Opción | Subida por viaje | A favor | En contra |
|---|---|---|---|
| **Ducto al fondo:** los workers tiran los objetos por un hueco y abajo se recogen | 0 | Sin viajes; encaja con el depósito en el fondo | La entrega no se confirma al tirar. Con tolvas (2,5 objetos/s cada una) harían falta unas 48 para 8 workers a 118 objetos/s, o alguien que recoja abajo |
| **Cofres en el piso**, que bajan cada 1 o 2 pisos | Menos de 10 | Lo que ya se está programando sirve tal cual; entrega confirmada | Hay que mover los cofres o vaciarlos en mochilas |
| Depósito fijo y rampa | Hasta 147 | Nada que mover | Maldición en cada viaje; desde la capa 4, mortal |

### Con la cuota de piedra cambia la cuenta (cálculo)

- La cuota es de 34.560 de piedra, el 1,6 % de la que saldrá. **Con 8 workers se llena en unos 5 minutos.** Después, la piedra sobra.
- El resto son unos 288.000 objetos (carbón, hierro y grava, extrapolados de las pruebas): unos 4.500 montones, **83 cofres dobles** o 167 mochilas.
- Con solo eso en el inventario, un sector llena unos 5 montones. **Bastaría un viaje por worker y piso** en vez de uno por sector.
- En la capa 1, cada viaje desde el fondo costaría como mucho 70 s de hambre: comida, no peligro.

**Recomendación:** depósito fijo en el fondo con rampa, como quería el usuario, y un viaje por piso. El programa solo recibe la posición del depósito, así que no depende de la capa; si el área acabara en la 4 o la 5, se usarían cofres en el piso.

## Falta saber

- **En qué capa estará el área.** Lo más probable, la 1 (usuario, 2026-12-24).
- Si el staff puede quitar la maldición a los workers: existe `/curse false`, con el permiso `mineinabyss.curse`. Habría que pedirlo; no se da por hecho.
- Qué hace en la práctica el plugin que compacta objetos con lo que caiga por un ducto.
