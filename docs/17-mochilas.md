# Parte 6: mochilas

Fecha: 2026-12-25. Cubre la especificación §10. **Probado en el juego** con 1 y 2 workers: [resultados](resultados/2026-12-25-mochilas.md). Números provisionales. El plugin es [ShulkerPacks](https://github.com/MineInAbyss/ShulkerPacks) (código leído en el commit `4f1618d`).

## Para qué

Un sector llena unas 20 a 22 casillas, así que hoy cada sector cuesta un viaje al depósito. Nueve mochilas guardan 243 montones: unos 11 sectores por viaje (cálculo). Con 64 sectores por piso y 8 workers tocan 8 a cada uno: **un viaje por piso**, y cae en la espera de cambio de piso.

El precio son dos clics más por montón y abrir cada mochila: unos 8 a 10 s por sector (cálculo). Compensa en cuanto el viaje de ida y vuelta pasa de eso.

## Cómo funciona el plugin

- Clic derecho sobre la mochila en el inventario: el servidor cancela el clic y un tick después abre una ventana de 27 casillas. Medido en el servidor real: 0,31 s.
- Guarda el contenido en el objeto un tick después de cada clic, y también al cerrar.
- **Bloquea los clics sobre una mochila igual a otra que ya tenga abierta cualquier jugador.** Dos mochilas son iguales si coinciden tipo, nombre y contenido: por eso cada una necesita un nombre distinto.
- El contenido de una mochila cerrada viaja en los datos del objeto: se sabe si cabe algo sin abrirla.

- **Permiso:** `shulkerpacks.use` es solo para operadores por defecto. En el servidor hay que dárselo a los workers.

## Qué mochilas usa

- Cualquier caja de shulker del inventario **con nombre puesto** y que no se repita en ese inventario. Recomendado: `W1-1` a `W1-9`, `W2-1`…, para que tampoco se repitan entre workers.
- Las que no tienen nombre o lo repiten no se tocan, y se avisa una vez en el registro.
- **Ninguna caja de shulker se entrega nunca en el depósito**, con nombre o sin él.

## Guardar

1. Cuando tocaría ir al depósito (fin de sector, o 3 casillas libres o menos) y las mochilas tienen sitio, **guarda allí mismo y sigue trabajando**.
2. Guarda lo mismo que entregaría en un cofre: ni picos, ni pociones, ni comida, ni las 64 piedras de parchar. **Lo valioso primero**, la piedra después.
3. Tras los clics cierra y mira qué quedó en el inventario que manda el servidor; lo que siga ahí se reintenta. Tres intentos; si falla, esa mochila no se usa hasta el próximo viaje, y se avisa.
4. No se reservan mochilas para minerales: cuando no cabe todo, se va al depósito, así que nada valioso se queda fuera.

## Vaciar

1. Va al depósito cuando ya no caben, cuando lleva 10 s sin sector asignado y lleva algo, o cuando el viaje era necesario por otro motivo (picos).
2. En el depósito vacía primero el inventario y después, por tandas: saca de las mochilas hasta casi llenar el inventario, compacta si toca y reparte en los cofres o la lava. Repite hasta dejarlas vacías.
3. La cuota cuenta lo que entra en los cofres, como hasta ahora. Lo que va en las mochilas aún no cuenta.
4. Si los cofres se llenan, espera con lo que le quede en las mochilas: no se pierde nada.

## Pociones, comida y picos

Solo se reponen en los viajes, y ahora hay menos:

- Con mochilas, cada viaje completa hasta **8 pociones** en vez de 3 (cálculo: 8 sectores por piso y algo más de uno por poción).
- Si se queda **sin ninguna** poción o sin comida, va al depósito en vez de guardar en el sitio. Si allí tampoco había, no vuelve a ir solo por eso.
- El pico se cambia con el 25 % en cualquier viaje; si baja al 10 % antes, provoca uno.

## Si algo se corta

Lo guardado está en la mochila, en el servidor: al volver se sigue desde lo que haya en el inventario. Una amenaza cierra la ventana al instante.

## Cómo se prueba

El banco compila ShulkerPacks desde su código, en ese commit, con la configuración pública por defecto. El código del plugin (GPL-3.0) no se copia al repositorio.

| Prueba | Debe cumplir |
|---|---|
| 4 sectores con 2 mochilas | Menos viajes que sectores; al final, mochilas vacías y todo en los cofres |
| Corte de red a mitad | Nada perdido ni contado dos veces |
| 2 workers con mochilas | Lo mismo, a la vez |
