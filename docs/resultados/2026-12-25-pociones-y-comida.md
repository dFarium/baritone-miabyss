# Pociones y comida

Fecha: 2026-12-25. Cartridge con Orey 26.3, 245 ms, 1 worker, piso de 5. **Una corrida por prueba, las 3 válidas.** Diseño: [docs/15](../15-pociones-y-comida.md).

| Prueba | Resultado | Bloques/s | Datos (`bench/runs/`) |
|---|---|---:|---|
| 4 sectores, 1 poción encima y 6 en el cofre | 3 bebidas; repuso 3, 1 y 1 | 12,37 | `2026-12-25-20-03-14-…` |
| 1 sector sin ninguna poción | Terminado, con un solo aviso | 7,30 | `2026-12-25-19-58-58-…` |
| 2 sectores, empieza con hambre 10 | Bajó a 6, repuso 16 panes y comió 2: hambre 16 | 14,11 | `2026-12-25-19-54-11-…` |

- Las pociones y la comida de trampa siguieron en su cofre, y las botellas vacías llegaron al de valiosos.
- **Sin Haste II se trabaja a algo más de la mitad del ritmo.**
- **Bloques por poción:** 1.524 de media aquí, con la última a medio usar al acabar el área. En una corrida anterior, descartada porque el banco no declaró los cofres, una sola dio 2.374. Para toda el área salen **entre 1.000 y 1.600 pociones** (cálculo con esa muestra pequeña), frente a las 931 estimadas sin contar viajes.
- Mejora posible: en los viajes la poción sigue corriendo. Con el depósito más lejos rendirá menos.

## Sin probar

- La poción real del servidor: no hay muestra de cómo llegan sus datos (`geary:prefabs`), así que hay que comprobarla la primera vez.
- El hambre en 3 o menos sin nada que comer, comer con poca vida, varios workers en el mismo cofre, y todo a la vez con picos y mesa.
