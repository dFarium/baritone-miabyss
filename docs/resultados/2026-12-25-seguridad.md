# Seguridad: retirada, cuarto seguro y muerte

Fecha: 2026-12-25. Cartridge con Orey 26.3, 245 ms, 2 sectores, piso de 5, cuarto con puerta de madera junto al depósito. **Una corrida por prueba, las 4 válidas.** Diseño: [docs/16](../16-seguridad.md).

| Prueba | Resultado | Bloques/s | Datos (`bench/runs/`) |
|---|---|---:|---|
| Modelo de `silkfang` a 6 bloques, durante 20 s | Una retirada; 0 roturas mientras duró y vuelta sola a los 32 s | 11,74 | `2026-12-25-20-33-23-…` |
| Modelo de un mob inofensivo | Siguió excavando, sin retirarse | 13,85 | `2026-12-25-20-38-31-…` |
| Muerte de uno de dos workers | El otro terminó las dos zonas; el muerto fue al cuarto y quedó detenido hasta reactivarlo, con un solo aviso | 17,88 | `2026-12-25-20-43-03-…` |
| Cuarto puesto, sin amenaza | Ninguna retirada | 13,82 | `2026-12-25-20-46-57-…` |

- En la retirada y en la muerte, la puerta quedó cerrada con el worker dentro.
- La vuelta al punto de trabajo tardó 5,7 s, con el cuarto a unos 30 bloques.
- **La calma cuenta desde que deja de haber una amenaza cerca, no desde que el mob desaparece:** en la prueba empezó a contar a los 2 s, al alejarse.
- En el banco el muerto suelta lo que lleva y nadie va a buscarlo. En la capa prevista del servidor real se conserva el inventario (dato del usuario), y ese caso no está probado.
- Al salir del cuarto, el worker deja la puerta abierta.

## Sin probar

- En el juego: la retirada por poca vida, comer dentro del cuarto, el aviso de los 5 minutos y la espera que se dobla. Solo los avisos y las esperas tienen prueba automática.
- Mobs con movimiento o daño, y los mobs reales del servidor.
- Retirarse desde un pozo sin abrir, con rampa, con el cuarto lejos o varios workers a la vez.
- Caídas, maldición y la hipótesis del techo.
