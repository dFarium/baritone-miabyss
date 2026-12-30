# Contexto operativo dado por el usuario

Respuestas del usuario del 2026-12-23. **Leer antes de hacerle preguntas: nada de esto se vuelve a preguntar.** Si algo cambia, se actualiza aquí.

## Objetivo y permiso
- El staff de Mine in Abyss le aprobó usar la herramienta una sola vez, para completar el área que van a limpiar. Condición: no sobrecargar el servidor.
- El usuario entiende que se refieren a no saturar la conexión con paquetes de cliente (interpretación suya).
- Las pruebas se hacen en local. También mencionó un clon propio con la misma configuración para jugar con amigos.
- Destino final (aclarado el 2026-12-23): un servidor propio, clon de Mine in Abyss con la misma configuración pública. El permiso del staff para el servidor público es aparte y de una sola vez.
- **Versión** (2026-12-23): el servidor real corre Cartridge 1.21.11 y el usuario espera que pase a 26.3. Se desarrolla para 26.3; en su instancia, `mining-probe` va en 1.21.11 mientras el servidor no cambie.
- El servidor real se reinicia en enero de 2027: empezará de cero, sin pociones, mochilas ni picos.

## Área
- 128 × 128 y 147 de alto, piedra sólida sin huecos: 2.408.448 bloques.
- En el subsuelo, rodeada de piedra por completo y aislada del exterior.
- Al liberar cierta altura empiezan a aparecer mobs.
- Las secciones del mapa son verticales, separadas por miles de bloques y sincronizadas entre sí. **Las transiciones las hace el usuario**; Baritone falla ahí.

## Cómo lo hizo antes
- 8 Baritone clásicos, 2 por esquina, en pasadas de 128 × 128 × 5 de alto, en horas con poca gente, más él minando con Haste.
- Él los defendía, recogía los objetos y parchaba: rellenaba los huecos que dejaban en suelo y paredes al picar minerales fuera del área.
- El servidor no se resintió, ni por el minado ni por los objetos en el suelo, que se compactan.
- Se perdieron muchos materiales. **Esta vez no quiere que pase.**

## Preferencias para esta vez
- **Permiso del staff: confirmado por el usuario** (2026-12-25). La excavación será en unos meses; el servidor de destino, las coordenadas y lo demás propio de ese momento se configuran desde el dashboard.
- **Límites del staff** (respuesta del 2026-12-24): son amplios, sin cifras. Le avisarán si debe bajar la cadencia. Por eso **la cantidad de workers y la cadencia se cambian desde el dashboard**, con la excavación en marcha.
- **Capas:** el programa no debe depender de la capa. Lo más probable es la capa 1, donde la maldición solo da hambre. Se aplica al subir 10 bloques desde el punto más profundo alcanzado desde la última vez.
- **Cuota de piedra: 10 cofres dobles por tipo**, `stone` y `cobblestone` (34.560 de cada uno). Todo lo demás se conserva entero: arena, grava, minerales y objetos de la capa. La cuota es el máximo a guardar; **la piedra que sobre se destruye en una estación de lava fija junto al depósito** (2026-12-25), que construye él. El piso se da por terminado sin bloques y sin objetos valiosos, aunque quede piedra tirada.
- **Picos** (2026-12-25): Fortuna para los minerales, que se compactan en bloques; Toque de seda para sacar `stone`; uno normal para `cobblestone`. **La cuota son 10 cofres dobles de `stone` y otros 10 de `cobblestone`**, 20 en total ([docs/14](14-herramientas.md)).
- Guardar una buena cantidad de piedra, con prioridad para minerales y objetos propios de la capa.
- **El depósito definitivo estará al fondo, fuera de los límites que se despejan** (2026-12-24). Lo más simple para el usuario es que sea el único; los depósitos temporales para acortar viajes son una opción. Para las pruebas, arriba.
- **La rampa al depósito ya existirá normalmente** (2026-12-24). Si no está, la excavan los workers en el primer bloque fuera del límite del área, serpenteando por un lado: cada tramo mide como máximo lo que mide ese lado.
- Él arma el depósito. Meta: una fila de inventario con mochilas (9) por worker.
- **Las vetas de Orey se quedan activadas** (decisión del 2026-12-24): los materiales que dan son valiosos. Existe `/orey toggle`, que las apaga para un jugador hasta que se desconecta; los workers no lo usan.
- **Que funcione solo importa más que el ritmo** (2026-12-24): se acepta algo de ineficiencia a cambio de no tener que intervenir.
- **El piso completo debe estar terminado antes de bajar de nivel** (regla del 2026-12-24): nadie empieza la pasada siguiente hasta que toda la actual esté despejada, recogida y verificada por todos.
- **El mineral que salga en las paredes también se saca, y después se parcha el hueco** (decisión del 2026-12-24), como él hacía a mano.
- Los workers se retiran solos ante mobs. Morir no es grave: esa capa conserva el inventario.
- **Decisiones del 2026-12-25:**
  - **Pico gastado sin recambio:** el worker queda a la espera y avisa.
  - **Muerte: el worker NO vuelve solo al trabajo**, para no exponerse otra vez a la amenaza. Reaparece, va al cuarto seguro, avisa y espera a que el usuario lo reactive.
  - **Habrá un cuarto seguro**, hecho por él: refugio ante mobs y estación de espera.
  - **Los workers estarán equipados desde el principio** (picos, pociones, comida y mochilas): se preparará del todo antes de empezar. No hay que programar un arranque sin recursos.
- Todas las instancias corren en su PC, más potente que el de la vez anterior (32 GB de RAM, 16 hilos, RX 7800 XT).
- No le preocupa la carga del servidor: seguir con el enfoque original.
- **Pasadas de 5 de alto en el caso real** (pedido del 2026-12-23), para mover menos al personaje por bloque minado.
- Los clientes de prueba arrancan sin sonido.
- Para acelerar las pruebas se pueden abrir varias instancias de Minecraft a la vez: su PC lo soporta.
- Guardar resultados parciales mientras avanzan las pruebas, si cuesta poco (pedido del 2026-12-24).
- Probar en áreas acotadas. El piso real de 128 × 128 se deja para las pruebas de punta a punta de la solución completa (2026-12-24).

- **Guardar anotaciones, resultados y pendientes en el repositorio al momento** (2026-12-29): entre compactaciones del chat se pierden.
- **Optimizar el worker** (2026-12-29): menos viaje y más acciones mientras viaja; actuar sin esperar la confirmación del servidor y rehacer lo que falle. La orquestación queda aparte por ahora.
- **Registros** (2026-12-29): los completos son solo para diagnosticar y optimizar. En el uso real, con el dashboard, escuetos y temporales: lo necesario para saber el estado actual.

## Economía del servidor
- Es de tipo RPG: los materiales se farmean o se comercian.
- La experiencia para reparar la sacaba de mobs y de un fallo del juego ya corregido. No contar con ese fallo.
- Su pico actual: netherite, Eficiencia V, Toque de seda, Irrompibilidad III y Reparación.

## Todavía por definir (preguntar solo cuando toque)
- Coordenadas del área, cuando exista el mapa nuevo.
- La versión del servidor: 1.21.11 o 26.3.

## Caminos (2026-12-29)

El usuario eligió Baritone solo para ahorrar trabajo. Acepta un buscador propio **si funciona en todas las condiciones en que se va a encontrar el worker**. Hasta comprobarlo en el juego, Baritone sigue siendo el predeterminado.
