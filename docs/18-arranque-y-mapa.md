# Arrancar un worker y límites del mapa

Fecha: 2026-12-25.

## Altura permitida

Leído en el código de [DeeperWorld](https://github.com/MineInAbyss/DeeperWorld) y en las secciones de la configuración pública (`server-config`, rama `develop`). No comprobado en el juego.

- El mundo va de Y −256 a 256, y cada sección del Abismo está en otra zona de X. La parte baja de una sección y la alta de la siguiente son **el mismo sitio**: unos 31 bloques.
- Ahí, lo que se rompe o se pone en una se repite en la otra, y al acercarse al borde el servidor teletransporta.
- Por eso el orquestador **solo admite áreas y sitios entre Y −224 y 224**. Un área de 147 de alto cabe entera en una sección.
- Vale para las secciones públicas. Si el servidor cambia sus puntos de referencia, hay que cambiar `LowestY` y `HighestY` en `Planner.cs`.
- Hay secciones cortadas a otra altura (por ejemplo, la capa 1 acaba en Y 73 en su última sección). Ahí no hay solape, pero la capa cambia: elegir el área entera dentro de una sola capa.

## Arranque desde un juego normal

**Probado en el juego** sin que el banco controle al worker (`--arranque`): 2 workers con mochilas (`2026-12-25-…-arranque-x2-…`) y un cierre del juego a mitad de sector (`…-arranque-x1-…-corte`), y un reinicio del servidor a mitad de sector (`2026-12-25-22-41-52-…-reinicio`): volvió solo y rompió otra vez a los 45 s del apagado, 30 de ellos de espera programada. Las tres válidas. Sin probar en el juego: F8, la expulsión y el cambio de mundo.

1. Cada instancia tiene un archivo `config/worker.json` con la dirección del orquestador y el token que dio el dashboard al darla de alta. **Sin ese archivo el mod no hace nada.**
2. Al entrar en el servidor se conecta solo y espera. Quien reparte el trabajo es el dashboard: hasta que se inicia el proyecto, el worker está quieto.
3. **Una tecla (F8) suelta el control** para jugar a mano, y otra pulsación lo devuelve. Soltado, el worker queda desconectado del orquestador y su sector pasa a otro. En pantalla se ve si está activo.
4. **Si se cae la conexión con el servidor, vuelve a entrar solo:** a los 30 s, y doblando la espera hasta 5 minutos. También si el servidor se apaga: `vanilla` manda una señal propia y Paper, el texto exacto «Server closed». Si tu servidor cambia ese texto (`shutdown-message` en `bukkit.yml`), el apagado contará como expulsión. **Si lo expulsan con cualquier otro motivo, no vuelve a entrar:** puede ser una decisión del staff. El dashboard lo muestra desconectado.
5. Al arrancar aplica los mismos ajustes que en las pruebas: no pausar en segundo plano, 60 fps como máximo y distancia de dibujo 2.
6. El bloqueo a 127.0.0.1 sigue igual hasta la tarea real.

## Cambio de mundo sin desconectar

El servidor público tiene un proxy que, si se cae el principal, pasa a los jugadores a otro servidor sin desconectarlos ([velocity.toml](https://github.com/MineInAbyss/server-config)). Un worker intentaría trabajar allí, con las mismas coordenadas.

- Si el juego cambia de servidor **dentro de la misma conexión**, el worker suelta el control y avisa en pantalla hasta pulsar F8.
- Al volver a entrar solo, compara la huella del mundo (dimensión y semilla cifrada que manda el servidor) con la de antes. Si no coincide, hace lo mismo.
- Dos servidores con la misma semilla no se distinguen por la huella.
- Falsas alarmas posibles: que el servidor reconfigure la conexión sin cambiar de mundo, o caerse tras pasar por un portal. El worker se queda suelto, sin riesgo, hasta pulsar F8.
