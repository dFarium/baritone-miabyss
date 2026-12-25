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

**Diseño; sin programar.** Hoy solo arranca un worker el banco de pruebas.

1. Cada instancia tiene un archivo `config/worker.json` con la dirección del orquestador y el token que dio el dashboard al darla de alta. **Sin ese archivo el mod no hace nada.**
2. Al entrar en el servidor se conecta solo y espera. Quien reparte el trabajo es el dashboard: hasta que se inicia el proyecto, el worker está quieto.
3. **Una tecla (F8) suelta el control** para jugar a mano, y otra pulsación lo devuelve. Soltado, el worker queda desconectado del orquestador y su sector pasa a otro. En pantalla se ve si está activo.
4. **Si se cae la conexión con el servidor, vuelve a entrar solo:** a los 30 s, y doblando la espera hasta 5 minutos. También si el servidor avisa de que se apaga. **Si lo expulsan con cualquier otro motivo, no vuelve a entrar:** puede ser una decisión del staff. El dashboard lo muestra desconectado.
5. Al arrancar aplica los mismos ajustes que en las pruebas: no pausar en segundo plano, 60 fps como máximo y distancia de dibujo 2.
6. El bloqueo a 127.0.0.1 sigue igual hasta la tarea real.
