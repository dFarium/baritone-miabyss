# Parte 6: depósito

Fecha: 2026-12-24. Paso 1 **probado en el juego**: [resultados](resultados/2026-12-24-deposito.md). Cubre la especificación §10 (mochilas aparte, en [docs/17](17-mochilas.md)) y §11.

## Dónde está

- **En las pruebas, arriba**, al lado del área (decisión del usuario, 2026-12-24), con una rampa de peldaños hasta el piso.
- **En la realidad, abajo**, en el fondo del volumen y **fuera de los límites del área** (usuario, 2026-12-24). Se llega por una rampa: ver [docs/09](09-maldicion-y-subida.md).
- **Uno solo y fijo para empezar.** Los depósitos temporales quedan como mejora: acortan el viaje, pero alguien tiene que llevar después lo guardado hasta el fondo. Se deciden cuando se mida cuánto cuesta un viaje. Como el depósito es una lista de posiciones, añadirlos no obliga a rehacer nada.
- **La escalera de mano queda descartada**: el servidor la prohíbe en las capas 1 a 3 y trepar gasta resistencia.
- La posición del cofre y el punto donde pararse son datos: cambiar el depósito de sitio no cambia el programa.

## La rampa al fondo

Decisión del usuario (2026-12-24): normalmente **ya existe**. Si no, se excava **en el primer bloque fuera del límite**, serpenteando por un lado del área; cada tramo mide como máximo lo que mide el lado.

Lo que se dedujo al decidirlo:

- **No hacen falta puertas:** la rampa va pegada al área, así que cada piso queda abierto a ella donde pasa por su altura. Por piso, eso toca a uno o dos sectores.
- Baja un bloque por paso. Con un lado de 128 y 147 de alto: un tramo entero y otro corto de unos 20, unos 450 bloques en total (cálculo).
- **El giro necesita un bloque más de fondo**, solo ahí: si el tramo de vuelta empezara justo debajo del de ida, chocaría con los peldaños de arriba.
- Hay que hacerla **entera antes del primer viaje**, porque el depósito está abajo.
- Por debajo del piso en curso la rampa es un túnel cerrado; por encima queda abierta al hueco, con riesgo de caída para quien baje desde la superficie.
- La rampa es un acceso: ni se tapia ni se cuenta como hueco de la pared.
- Un worker en un pozo aún sin conectar con el sector de la rampa no puede salir a depositar hasta que se abra paso.

### Cómo quedó implementada

Programada el 2026-12-24; **probada en el juego** por los cuatro lados y con 1, 2 y 4 workers; con depósito, solo por el norte ([resultados](resultados/2026-12-24-paredes-y-rampa.md)).

- **Se pide por proyecto:** `ramp: { side }` (`north`, `south`, `east` o `west`), con un lado de 4 o más. Sin él no se excava nada: se supone que ya existe. **Una rampa existente hay que declararla en `openings`** (una o varias cajas, hasta 256): si no, el worker no recoge lo que caiga en ella y puede tapiarla al arreglar paredes.
- **Trazado** (`orchestrator/src/Orchestrator/Ramp.cs`, única fuente): los puntos donde van los pies, de `maxY` a `minY`, uno más abajo cada vez, por la primera fila de fuera del lado. En cada punto se despejan 3 casillas. En la esquina rodea por la segunda fila: (fin, fila 1, h) → (fin, fila 2, h−1) → (fin−1, fila 2, h−2) → (fin−1, fila 1, h−3). La configuración lleva los puntos.
- **Reparto:** un piso previo, el −1, con un solo sector cuya caja envuelve la rampa. Hay que excavarlo y repasarlo antes del primer piso; `TaskAssigned` lleva además `ramp: true`. El volumen que cuenta es 3 por punto.
- **Excavación** (`RampTask`): de pie en un punto despeja el siguiente de arriba abajo, pone piedra si le falta el apoyo y tapa el agua o la lava pegada; si no puede, o no tiene piedra, queda en `WAITING_FOR_OPERATOR` y sigue intentando. Retomada a medias, salta lo hecho mirando el mundo. El repaso la recorre sin tocar nada.
- **Accesos:** las casillas y los apoyos de la rampa no se pican ni se tapan al arreglar paredes.
- **Objetos en los peldaños:** los del peldaño a la altura del suelo del sector se recogen asomándose. A por los demás, a cualquier altura del piso, se va andando al acabar el sector y se vuelve. Vale para la rampa y para cualquier acceso declarado.
- **Llegar andando:** la inundación (`Flood`) sube de uno en uno y baja hasta tres. Sirve para saber si el cofre se alcanza estando a otra altura y por dónde entrar a un sector viniendo de abajo (lado del sector; si no, boca del pozo). Con tope de casillas o chunks sin cargar la respuesta es «no se sabe» y se supone que sí.

Pruebas en el juego, desde `bench/` (la rampa por el norte; con `--deposito`, los cofres a su final, en el fondo):

1. `node src/orchestrated-cli.ts --ports=100 --workers=1 --sectores=1x1 --rampa=existe --deposito=1`
2. `node src/orchestrated-cli.ts --ports=100 --workers=1 --sectores=1x1 --rampa=excavar`
3. `node src/orchestrated-cli.ts --ports=100 --workers=1 --sectores=1x1 --alto=10 --rampa=excavar --deposito=1`

## Cuándo va

1. **Al terminar cada sector.** Son 1.280 bloques, unas 20 a 22 casillas de 36, y ya no queda nada en el suelo.
2. **Antes, si quedan 3 casillas libres o menos**, en cuanto la excavación pueda soltarse.

## Qué deja y qué conserva

Conserva el pico, las pociones, la comida y **64 de piedra** para parchar (cantidad provisional). Deja todo lo demás.

## Piedra sobrante: la estación de lava

Decisión del usuario (2026-12-25): la cuota máxima es de **10 cofres dobles (34.560) por tipo**, `stone` y `cobblestone` ([docs/14](14-herramientas.md)), y la piedra que sobre se destruye en una **estación de lava fija junto al depósito**. Sustituye a lo aprobado el 2026-12-24 (soltarla en una zona terminada y, después, un cubo de lava por worker): así nadie lleva lava, no se abre ningún hueco en el piso y no queda piedra suelta que se vuelva a recoger.

**La construye el usuario una vez** y la declara en `storage` con la categoría `lava`: `chest` es la casilla de la lava y `stand`, donde se para el worker. Una como máximo, y solo si hay algún cofre `stone`. Sin ella todo sigue como antes. **Probada en el juego** con 1 y 4 workers ([resultados](resultados/2026-12-25-estacion-de-lava.md)).

Forma recomendada, de fuera hacia el fondo: casilla para pararse, **un bloque de 1 de alto** y la lava detrás, encerrada por los otros tres lados. El bloque evita que un worker empujado por otro caiga dentro. **Los cofres, a 4 casillas o más de la lava:** la lava prende fuego cerca de la madera hasta a 3 (según las reglas del juego; no lo hemos medido).

### Cuándo se tira

| Situación | La piedra va a |
|---|---|
| Cuota sin llenar | Los cofres `stone`, en orden |
| Cuota sin llenar, pero todos los de `stone` llenos | La lava |
| Cuota llena | La lava; si no se puede usar, los cofres `stone` con sitio |
| Nada de lo anterior | Espera en `WAITING_FOR_OPERATOR` y lo reintenta cada 15 s |

- Solo se tira `stone` y `cobblestone`, cada una según su cuota, y solo por encima de las 64 de reserva. Lo valioso nunca tiene la lava como destino, aunque su cofre esté lleno.
- Antes de tirar se comprueba que en la casilla hay lava y que un objeto lanzado desde ahí cae dentro. Si no, la estación se da por no disponible y no se tira nada.
- Un montón cada 3 ticks, como los clics del cofre, con el inventario confirmado después por el servidor.
- Uno a la vez: si está ocupada, el siguiente espera a unos pasos.
- Lo destruido no se anota en `deposits`: la cuota cuenta solo lo guardado.

## Cómo deposita

1. Baritone lo lleva junto al cofre y lo abre.
2. Pasa los montones de uno en uno, con un clic cada 3 ticks: unos 7 por segundo, un ritmo de persona.
3. **Un montón cuenta como entregado cuando el servidor lo confirma**, no al hacer clic. Lo que vuelva al inventario se intenta otra vez.
4. Cierra, vuelve al punto de trabajo y sigue.
5. Si el juego se cierra a mitad, al volver termina de depositar lo que aún lleve encima.

## Orden de las pruebas

| Paso | Prueba | Debe cumplir |
|---|---|---|
| 1 | Cofre sin fondo: se vacía solo y cuenta lo recibido | Entregado + inventario = recogido, por tipo |
| 1 | Inventario casi lleno a mitad de un sector | Va antes de llenarse y no pierde nada en el suelo |
| 1 | El juego se cierra a mitad de un traspaso | Nada perdido ni contado dos veces |
| 2 | Varios cofres por categoría, uno se llena a mitad | Pasa al siguiente |
| 3 | Todos llenos | Para y avisa sin tirar nada; sigue cuando hay sitio |
| 4 | Varios workers en los mismos cofres | Nadie pierde nada si otro ocupa el hueco |
| 5 | Mochilas | Lo mismo |

## Corridas del paso 1

Hechas el 2026-12-24, las 7 válidas. Desde `bench/`, de una en una:

1. `node src/team-cli.ts --ports=100 --workers=1 --prueba=rampa --rep=1`
2. `node src/team-cli.ts --ports=100 --workers=1 --deposito --rep=1`
3. `node src/team-cli.ts --ports=100 --workers=1 --deposito --prueba=lleno --rep=1`
4. `node src/team-cli.ts --ports=100 --workers=1 --deposito --prueba=deposito-corte --rep=1`
5. `node src/team-cli.ts --ports=100 --workers=1 --rep=1`
6. `node src/team-cli.ts --ports=100 --workers=1 --prueba=visita-corte --rep=1`
7. `node src/team-cli.ts --ports=100 --workers=2 --alto=7 --lento=W2:20 --rep=1`

## Varios cofres y varios workers (pasos 2 a 4)

Implementado el 2026-12-24 para el controlador `orquestado` y **probado en el juego**: [resultados](resultados/2026-12-24-deposito-equipo.md). Falta el caso de quedarse lleno en un pozo sin salida.

- **Cofres:** todos los de `stone` y `valuables` de la configuración, en orden, cada uno con su punto donde pararse. La piedra (solo `cobblestone`) va a `stone` y lo demás a `valuables`; si una categoría no tiene ningún cofre, va a la otra.
- **Cofre lleno** (nada de lo que queda cabe, con el contenido que manda el servidor): no es un error; se pasa al siguiente. Si ya está lleno al abrirlo, no se hace ningún clic. Que no se confirme algo que sí cabe, o que la ventana no abra, sigue siendo un error. Los marcados llenos se prueban al final.
- **Un `DepositMade` por cofre visitado.**
- **Todos llenos:** el worker se queda donde está, en `WAITING_FOR_OPERATOR`, y cada 15 s vuelve a probar desde el primero. El orquestador anota un aviso al entrar en la espera. Conserva la asignación; mientras espera no recibe otra.
- **Camino:** estando al nivel del punto de parada, antes de salir se comprueba (como mucho una vez por segundo) que se llega andando por casillas pisables. Si no, con más de 3 casillas libres el depósito queda pendiente y se sigue trabajando; con 3 o menos, espera quieto.
- **Fuera de la planta del área** no se recorta el objetivo con `safeX` ni se vigila la caída bajo el piso.

Límites conocidos: una pausa a mitad de un traspaso deja sin anotar lo ya guardado en ese cofre; los workers comparten los puntos de parada; si todos quedan sin camino y sin sitio, nadie abre paso.

### Pruebas con `bench:orq`

Nicho en la pared norte, fuera del área, al nivel del piso, con puerta de 3 × 3 al sector 0,0 y N cofres dobles por categoría. Sin vaciado por RCON. Desde `bench/`:

1. `node src/orchestrated-cli.ts --ports=100 --workers=1 --sectores=1x1 --deposito=1`
2. `node src/orchestrated-cli.ts --ports=100 --workers=1 --sectores=1x1 --deposito=2 --prueba=cofre-lleno`
3. `node src/orchestrated-cli.ts --ports=100 --workers=1 --sectores=1x1 --deposito=1 --prueba=cofres-llenos`
4. `node src/orchestrated-cli.ts --ports=100 --workers=2 --sectores=2x1 --deposito=2`

Válida si, por tipo, soltado = inventarios + cofres; lo anotado en `deposits` = lo que hay en los cofres; cada cosa en su categoría; y ninguna rotura fuera del área.

- **Subir activa la maldición del Abismo**, con efectos mortales desde la capa 4. Opciones y recomendación en [docs/09](09-maldicion-y-subida.md).
