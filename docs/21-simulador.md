# Simulador: optimizar sin abrir Minecraft

Acordado con el usuario el 2026-12-29. Diseño; sin programar. Se apoya en la [grabación completa](20-grabacion.md).

## Para qué

Comparar heurísticas (orden de objetos, paredes, carriles, reparto) sobre muchos mapas, solo con la CPU, y llevar al juego únicamente la mejor.

## Vetas por posición (opción A, elegida por el usuario)

Hoy Orey sortea en cada rotura, cerca de un 3 %, y la veta reemplaza bloques vecinos: dos corridas nunca son iguales. Aquí el azar sale de `semilla + coordenadas del bloque roto`:

- si da premio, qué mineral, de qué tamaño y en qué orden de vecinos crece;
- igual para cualquier worker y momento;
- si un vecino ya se picó, se salta: **la veta sale recortada**, como en el servidor. Por eso el mineral total puede cambiar con el orden de picado.

Descartado como banco principal: mineral puesto desde el inicio. Queda para aislar una pieza, como el orden de las paredes.

## Cómo se compara

Las heurísticas se comparan **sobre las mismas semillas**, mapa a mapa. No basta el tiempo total, porque el trabajo varía. De cada mapa se guarda:

| Dato | Detalle |
|---|---|
| Bloques | Cuántos y de qué tipo |
| Minerales | Cuántos y de qué tipo, incluidos los perdidos por veta recortada |
| **Posición de cada mineral** (pedido del usuario) | Coordenadas; interior, pared, esquina o suelo; altura; profundidad en la pared; distancia al worker al aparecer |
| Coste | Segundos por bloque, por mineral y por tipo de posición; camino recorrido; objetos perdidos |

Así se distingue si una heurística es mejor o si le tocó mineral más fácil. Se mira la media, la dispersión, los peores casos y en cuántos mapas gana cada una.

## Semillas

- Meta del usuario: cientos de miles, en paralelo por CPU. La velocidad real está **sin medir**.
- Conjuntos separados: uno para optimizar y otro, que no se toca, para confirmar.
- Los peores mapas se guardan como casos fijos de prueba.

## Cuándo se puede confiar en él

1. Con la heurística actual y las vetas grabadas, reproduce los tiempos reales con menos de un 10 % de diferencia, en total y por estado.
2. Las vetas por posición dan la misma cantidad por rotura, reparto por tipo y tamaño que las grabaciones con Orey.
3. La mejora prevista se confirma en el juego. Si no aparece, se corrige el modelo antes de seguir.

Muchas semillas reducen el azar, **no los errores del modelo**: si el simulador camina o recoge distinto que el juego, se equivoca igual en todas.

## Orden

1. Grabación completa y una corrida que pase la comprobación.
2. Simulador de la recogida final, calibrado.
3. Vetas por posición y muchas semillas.
4. Paredes, carriles y reparto.
5. La misma regla de vetas en el servidor de pruebas, en lugar del sorteo de Orey. La confirmación final sigue siendo con Orey.

Cada heurística vive en código sin Minecraft, el mismo que usa el mod.
