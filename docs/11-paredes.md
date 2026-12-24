# Parte 6: mineral en las paredes y parchado

Fecha: 2026-12-24. Diseño; en programación desde el 2026-12-24, con el depósito ya probado. Cubre la especificación §9 y la decisión del usuario del 2026-12-24: el mineral de las paredes se saca y el hueco se parcha.

## Qué cuenta como pared

- El contorno del área **completa** y el suelo del último piso. **El techo del primer piso no:** encima del área ya está abierto, como en la cuenca de las pruebas.
- El límite con el sector de otro worker no es pared: ahí no se parcha nada.
- Los accesos, como la puerta de la rampa y el depósito, se excluyen por coordenadas: son un dato del proyecto.

## Cuándo

Al terminar cada sector que toque el contorno, **antes de ir al depósito**: el mineral va en el mismo viaje y queda piedra para parchar.

## Cómo

1. **Buscar:** los bloques de fuera del área que toquen una casilla ya despejada y sean mineral.
2. **Sacar:** se pica el mineral y se mira qué queda a la vista detrás. Si hay más, se sigue la veta.
3. **Límite:** solo lo que se alcance **sin salir del área**. Lo más hondo se deja. El worker nunca entra en el hueco.
4. **Recoger** lo que haya caído, también dentro del hueco si se alcanza.
5. **Rellenar** con piedra del inventario, de lo más hondo a la superficie, para no dejar huecos oscuros donde aparezcan mobs.
6. **Verificar:** cada bloque colocado cuenta cuando el servidor lo confirma. El sector no termina con huecos en la pared.

## Casos raros

| Caso | Qué se hace |
|---|---|
| Al picar en la pared sale otra veta (3 % por rotura) | Se sigue igual, con un tope de 64 bloques por hueco; pasado el tope, se rellena y se avisa |
| Cae grava de fuera | Se recoge, se vuelve a mirar y se rellena |
| Aparece agua o lava | Se tapa enseguida, antes que nada; el mineral de detrás se deja |
| Falta piedra | Se espera a tenerla del propio sector; si no hay, se avisa |
| Lo recogido no cabe | Primero se parcha, después se va al depósito |
| El servidor rechaza el bloque colocado | Se reintenta; a la tercera vez se avisa |
| El juego se cierra con un hueco abierto | No se guarda nada: quien retome el sector vuelve a mirar la pared y tapa todo hueco en su superficie |
| Ya había un hueco o una cueva en la pared | Se tapa solo la superficie |

## Qué cambia en lo ya hecho

- Hoy, una rotura fuera del área o un bloque colocado invalida una corrida. Con paredes activadas solo se admiten **los que correspondan a un mineral de la pared y a su parche**; el resto sigue invalidando.
- La reserva de 64 de piedra pasa a depender de los huecos abiertos.
- **Un hueco en la superficie de la pared es, por sí mismo, trabajo pendiente.** El repaso del piso también la mira, así que no hace falta guardar parches en el orquestador.
- Se activa por proyecto; sin activar, todo queda como hoy.

## Cómo se prueba

Un sector de 16 × 16 × 5 con minerales puestos a propósito en la pared:

1. Un mineral suelto en cada pared y en el suelo final.
2. Una veta que entra 3 bloques y otra que entra más de lo alcanzable.
3. Grava encima, agua detrás y lava detrás.
4. Cierre del juego con un hueco abierto.

Al final, la pared debe estar completa, sin mineral alcanzable y con todo lo soltado recogido.
