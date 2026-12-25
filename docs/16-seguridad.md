# Parte 6: mobs, retirada y muerte

Fecha: 2026-12-25. Cubre la especificación §16. **Retirada, cuarto y muerte probados en el juego** con mobs simulados: [resultados](resultados/2026-12-25-seguridad.md). Números provisionales.

Decidido por el usuario (2026-12-25): habrá un **cuarto seguro** hecho por él, y **quien muere no vuelve solo al trabajo**.

## Qué es una amenaza

- Los mobs del servidor no llegan con su tipo: se reconocen por las piezas `item_display` con modelo `modelengine:<mob>/<parte>` ([sesión](resultados/2026-12-23-sesion-manual.md)).
- **Inofensivos conocidos:** una lista sacada de la configuración pública. **Todo lo demás cuenta como peligroso**, incluidos los desconocidos. Los mobs hostiles de Minecraft normal, también.
- **Amenaza:** uno peligroso a 12 bloques o menos y a la vista, o a 5 o menos aunque no se vea; o recibir daño de una entidad. Tras la roca no molesta.

## Retirada

1. Es una emergencia: suelta lo que esté haciendo al instante, también a mitad de un bloque, un cofre o un trago.
2. Va al cuarto seguro con Baritone, sin romper ni poner nada, y sin combatir.
3. Espera hasta que pasen **30 s sin amenazas** a la vista y vuelve solo al punto de trabajo.
4. **Contra las idas y vueltas:** si tiene que retirarse otra vez antes de 2 minutos de trabajo, la espera se dobla, hasta 5 minutos.
5. Si pasa más de 5 minutos retirado, por una amenaza o porque la vida no vuelve, avisa una vez.
6. **Sin camino al cuarto** (un pozo sin abrir): sigue excavando, que es lo que le abre la salida, y lo vuelve a mirar cada segundo.

También se retira con **4 corazones o menos** aunque no vea nada, y vuelve con 8 o más. Ya en el cuarto y sin nada cerca, come: sin el hambre cubierta la vida no vuelve.

## Cuarto seguro

- Categoría `safe` en `storage`: de 1 a 8 sitios, uno por worker; `stand` es donde se para. Si hay menos sitios que workers, comparten.
- Es también la **estación de espera**: con el proyecto en pausa o sin trabajo asignado, el worker espera ahí y no encima de un sector ajeno.
- Para el usuario: cerrado por los lados y por arriba, con puerta de madera (Baritone la abre, y el worker la cierra al llegar a su sitio; por eso la puerta debe quedar a 4 casillas o menos de algún sitio) y a menos de 200 bloques andando del trabajo.
- Sin cuarto declarado: ante una amenaza se queda quieto, avisa y sigue cuando pase.

## Muerte

1. Se anota con el lugar y la causa, y reaparece.
2. **Suelta su sector**, para que otro lo termine: si lo retuviera, el piso no se cerraría.
3. Intenta llegar al cuarto seguro. Si no puede, se queda donde reapareció y avisa aparte.
4. En la capa prevista se conserva el inventario (dato del usuario, [docs/05](05-contexto-operativo.md)). Donde no se conserve, lo que llevaba queda en el suelo y nadie va a buscarlo.
5. Queda **detenido hasta que el usuario lo reactive** desde el dashboard. Cerrar y abrir el juego no lo reactiva.

## Cómo se prueba

En local no están los mobs del servidor. Se usan piezas `item_display` con modelo `modelengine:…` puestas a mano, que es lo que ve el cliente. Lo que no se puede comprobar aquí: el alcance y la velocidad de los mobs reales, y si alguno entra en el cuarto.
