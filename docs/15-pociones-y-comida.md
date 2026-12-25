# Parte 6: pociones y comida

Fecha: 2026-12-25. Cubre la especificación §12 y la parte de hambre de §16. **Probado en el juego** con 1 worker ([resultados](resultados/2026-12-25-pociones-y-comida.md)). Los números son provisionales y están en un solo sitio.

## Pociones de Haste II

- **Son una ayuda, no un requisito.** Sin ellas se sigue trabajando más lento, con un solo aviso hasta que vuelva a haber.
- **Cuándo se bebe:** en la excavación, con los pies en el suelo y sin un bloque a medias, cuando al efecto le quedan 2,5 s o menos. Beber tarda 1,85 s, así que el efecto casi no se corta.
- **Cuándo no:** si queda poco sector (menos de 150 bloques), si hay un viaje pendiente al depósito, en el repaso, en los trayectos o en cualquier espera. Se gastaría andando.
- **Qué se bebe:** una poción cuyo contenido dé Haste II o más. Las del servidor son objetos propios (`mineinabyss:haste_potion_upgraded`); si no muestran su efecto al cliente, se reconocen por una lista de nombres configurable.
- **Cuántas se llevan:** 3. Se completan en cada visita al depósito, desde los cofres `potions`.
- **Botellas vacías:** se guardan con lo valioso, como todo lo demás.

## Comida

- **Cuándo se come:** con el hambre en 14 o menos, o en 17 o menos si falta vida, que es cuando regenera. Mismas condiciones de quietud, pero también vale durante el repaso.
- **Cuánta se lleva:** al depositar, si quedan menos de 16, se toman montones enteros hasta tener 32 o más, desde los cofres `food`. Se hace tras descargar y antes que las pociones, para que quepa.
- **Qué se come:** lo que alimente sin efectos malos; nada de carne podrida, ojo de araña ni parecidos.
- **Sin comida:** aviso una vez y se sigue. Con el hambre en 3 o menos y nada que comer, espera en `WAITING_FOR_OPERATOR`: a 0 se pierde vida.

## Cómo encaja

- Una actividad por tick, como siempre: beber y comer son tareas con su prioridad (§17), y la excavación cede solo cuando puede soltarse.
- La casilla del pico se recupera al terminar. Si algo interrumpe, se suelta el objeto sin consumirlo.
- En el depósito, el orden es picos, pociones, comida, mesa y cofres.
