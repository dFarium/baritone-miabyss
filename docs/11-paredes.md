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
5. **Rellenar** con piedra del inventario, de lo más hondo a la superficie. Los huecos del **suelo** se tapan nada más abrirlos, para no caer en ellos al cruzar el sector; lo que quede dentro sale al taparlos. Se hace para no dejar huecos oscuros donde aparezcan mobs. Entre dos bloques puestos pasan al menos 4 ticks, el ritmo del clic mantenido de un jugador.
6. **Sin esperar al servidor** (decisión del usuario, 2026-12-29): se da por hecho lo pedido y, si el servidor lo deshace, la casilla reaparece como pendiente y se rehace. El sector no termina con huecos a la vista en la pared.

## Casos raros

| Caso | Qué se hace |
|---|---|
| Al picar en la pared sale otra veta (3 % por rotura) | Se sigue igual, con un tope de 64 bloques por hueco; pasado el tope, se rellena y se avisa |
| Cae grava de fuera | Se recoge, se vuelve a mirar y se rellena |
| Aparece agua o lava | Se tapa enseguida, antes que nada; el mineral de detrás se deja |
| Falta piedra | Se espera a tenerla del propio sector; si no hay, se avisa |
| Lo recogido no cabe | Primero se parcha, después se va al depósito |
| El servidor rechaza el bloque colocado | Se rehace, 1 s después de la última puesta; al pedirlo por 4.ª vez la corrida falla |
| El servidor deshace la rotura de un mineral | Se rehace; al pedirlo por 4.ª vez se da por imposible. La grava que vuelve a caer no cuenta |
| El juego se cierra con un hueco abierto | No se guarda nada: quien retome el sector vuelve a mirar la pared y tapa todo hueco en su superficie |
| Al tapar, la piedra empuja un objeto y queda enganchado en el canto de la pared, a más de 2 bloques del suelo | Se deja: no se alcanza ni saltando. En las pruebas se cuenta aparte (`enRepisa`) y se admiten 2 por corrida |
| Ya había un hueco o una cueva en la pared | Se tapa solo la superficie |

## Qué cambia en lo ya hecho

- Hoy, una rotura fuera del área o un bloque colocado invalida una corrida. Con paredes activadas solo se admiten **los que correspondan a un mineral de la pared y a su parche**; el resto sigue invalidando.
- La reserva de 64 de piedra pasa a depender de los huecos abiertos.
- **Un hueco en la superficie de la pared es, por sí mismo, trabajo pendiente.** El repaso del piso también la mira, así que no hace falta guardar parches en el orquestador.
- Se activa por proyecto; sin activar, todo queda como hoy.

## Qué quedó hecho

Implementado el 2026-12-24, solo en el controlador `orquestado`. **Probado en el juego** ([resultados](resultados/2026-12-24-paredes-y-rampa.md)).

- **Activación:** `repairWalls` (por defecto `true` en la API) y `openings` (cajas), guardados en `projects.repair_walls` y `project_openings` (migración `Paredes`, solo añade) y enviados en la configuración. Los proyectos que ya existían quedan sin paredes.
- **Decisión** (`core/Walls.java`, con pruebas): qué picar, qué tapar y en qué orden. La lista de minerales está en `core/Ores.java`.
- **En el juego** (`WallRepair.java`): corre al final del sector, antes de entregarlo y del depósito. Se acerca sin salir del sector, a puntos desde los que ya se ve la casilla (como mucho 4 intentos); sin ninguno, la da por inalcanzable. No espera tras romper ni tras poner. Con un hueco a medias no cede el control (tampoco a una pausa), salvo que falte piedra.
- **Orden, hueco por hueco** (2026-12-29, [probado en el juego](resultados/2026-12-29-tiempos-del-worker.md)): un hueco es lo conectado cara a cara entre mineral de la superficie, casillas abiertas y el mineral o grava que las rodea. Primero cualquier fluido y luego cualquier hueco del suelo; después, en el hueco en curso, sacar el mineral, tapar de lo más hondo a lo más cercano y recoger, y se pasa al hueco más cercano. La recogida solo va a lo que ya se puede coger (10 ticks) y está a 4 bloques, medio segundo por objeto; lo demás lo recoge el repaso.
- **Revisión final:** con el sector limpio de objetos y bloques se vuelve a mirar la pared, no antes de 20 ticks desde la última rotura o puesta (grava, fluidos y rechazos). Si hay algo se vuelve a ella, como mucho 3 veces; solo entonces falla la corrida si queda algo a la vista.
- **Repaso:** con un hueco, fluido o mineral en la pared de su sector, `clean=false`.
- **Migraciones:** con dos, dos orquestadores que arrancan a la vez podían chocar (EF suelta el bloqueo entre una y otra); `Database.Migrate` ahora repite.

Límites conocidos:

- Un objeto medio metido en la pared flota y no cae. Se coge saltando hasta 3 de alto; a 4 se pierde.
- Una veta se sigue como mucho 1 bloque por encima del sector. Lo de más arriba queda a la vista en la pared del piso ya cerrado.
- Si la veta dobla, puede quedar un hueco de 1 bloque detrás de la pared ya entera: se alcanza a picar, pero no a tapar. Se anota en el registro.
- La lava de detrás de un mineral puede quemar lo que este suelta.
- Sin esperas, un rechazo de una casilla honda puede llegar con la de delante ya tapada: queda un hueco detrás de la pared entera, que no se ve ni se alcanza.
- Un bloque no entero que no se puede sustituir (losa, antorcha) no se toca ni se tapa.
- Un mineral que se ve tras un fluido se deja, salvo el que ya daba al área.
- La grava de una pared que no ha caído se deja puesta.
- El tope de 64 cuenta los bloques rotos en un mismo hueco; las casillas pegadas al área se sacan siempre.

## Cómo se prueba

Con `bench:orq`, desde `bench/`: `--paredes` las activa y `--prueba=paredes` pone antes los casos. Válida si las roturas de fuera son mineral (o grava caída en un hueco) de quien excava un sector pegado; solo se pone piedra y fuera del área; al final la capa de pared es toda piedra (salvo accesos); y lo soltado = inventarios + cofres + colocada.

Un sector de 16 × 16 × 5 con minerales puestos a propósito en la pared:

1. Un mineral suelto en cada pared y en el suelo final.
2. Una veta que entra 3 bloques y otra que entra más de lo alcanzable.
3. Grava encima, agua detrás y lava detrás.
4. Cierre del juego con un hueco abierto.

Al final, la pared debe estar completa, sin mineral alcanzable y con todo lo soltado recogido.
