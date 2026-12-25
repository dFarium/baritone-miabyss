# Parte 8: dashboard

Fecha: 2026-12-24. Primera versión, con workers simulados. Cubre la especificación §20 en lo que hoy tiene datos.

## Cómo se arma

- `dashboard/`: Vue 3, TypeScript y Vite.
- **Lo sirve el propio orquestador**, ya compilado, en `http://127.0.0.1:5280`. Al ser el mismo origen no hace falta CORS ni otro programa abierto.
- El orquestador solo acepta páginas de su propio origen. Las demás siguen recibiendo 403.
- **SignalR** (`/hub/dashboard`) envía el estado completo al conectar y cuando cambia, como mucho una vez por segundo. Si se corta, la página lo dice, reintenta y no muestra datos viejos como actuales.
- Las órdenes van por la API que ya existe. La página no decide nada: refleja lo que confirma el orquestador.

## Qué muestra

1. **Proyecto:** crear con coordenadas y tamaños; iniciar, pausar, reanudar y detener. Detener pide confirmación.
2. **Progreso:** volumen despejado, piso abierto, ritmo del último minuto y tiempo restante estimado, marcado como estimación.
3. **Mapa del piso:** un cuadro por sector con su estado y el worker que lo tiene. Se puede mirar otro piso.
4. **Ajustes en marcha:** workers activos, cadencia y cuota de piedra. Pedido del usuario, por si el staff pide bajar el ritmo.
5. **Workers:** conexión, estado, sector, avance y último latido; dar de alta uno nuevo y mostrar su token una vez.
6. **Avisos:** cuota llena, sectores que se rehacen, plazos vencidos y desconexiones.

## Ampliación (2026-12-25)

Va en dos pasos. El primero está hecho y sus datos se vieron llegar desde el juego (`bench/runs/2026-12-25-…-sin-picos-…-mochilas2`); de los avisos nuevos, solo `no_pick` se provocó allí. El segundo está sin programar.

### Paso 1: ver cómo está cada worker

- El latido lleva, además, un `status` opcional: posición, vida, hambre, segundos de prisa minera, durabilidad del pico más gastado en %, pociones, unidades de comida, casillas libres del inventario y de las mochilas. Sin mochilas o sin pico, el dato no se envía.
- **Solo en memoria:** el orquestador guarda el último de cada worker y no escribe en la base. Al desconectarse deja de mostrarse, para no enseñar datos viejos como actuales.
- Avisos nuevos, una vez por causa: `no_potions`, `no_food`, `no_pick` y `storage_full`. Van por el campo `alert` que ya existe.
- Panel de logística: la lista de sitios declarados por categoría con sus coordenadas, y lo guardado frente a la cuota. No dice cuánto queda libre en cada cofre: nadie lo sabe sin abrirlo.

### Paso 2: configurar la tarea real

- Declarar y corregir desde la página los cofres, la mesa, la lava, el cuarto seguro, los accesos y la rampa, al crear el proyecto y también con él en pausa. Hasta ahora solo se podía por la API.
- Con el proyecto en pausa se corrigen los sitios y los accesos. El área y la rampa no: de ellas sale el reparto en sectores.
- El servidor de destino, elegido de una lista de servidores permitidos que se edita en la página. Si el worker está en otro, no trabaja y avisa (`wrong_server`). **El mod sigue bloqueado a 127.0.0.1** hasta que llegue la tarea real: la página lo dirá.

## Cómo se prueba

- Pruebas del servidor: hub, origen propio y ajeno, y estado enviado tras cada cambio.
- Un simulador que se lanza aparte conecta workers falsos por WebSocket, para ver el dashboard funcionando sin Minecraft.
- Recorrido en un navegador real, con capturas: crear, iniciar, bajar de 8 a 3 workers, pausar, desconectar uno y reiniciar el orquestador.

## Resultado

- Recorrido completo en Edge, sin errores en la consola: `npm run recorrido` ([README](../dashboard/README.md)).
- Con el área real simulada (1.920 sectores y 600.000 muestras de avance), llega un envío cada 1,1 s, de 193 KB. Al ser dentro del mismo PC, no hace falta reducirlo.
- El tiempo restante no cuenta los repasos.
- Sin probar: el modo de desarrollo de Vite y un lector de pantalla.
