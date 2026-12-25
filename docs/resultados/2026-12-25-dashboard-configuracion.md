# Dashboard: estado de los workers y configuración en pausa

Fecha: 2026-12-25. Cartridge con Orey 26.3, 245 ms, 2 sectores, piso de 5. Una corrida por prueba. Diseño: [docs/13](../13-dashboard.md).

| Prueba | Resultado | Datos (`bench/runs/`) |
|---|---|---|
| Quedarse sin picos, mirando lo que recibe la página | Llegaron posición, vida, hambre, prisa, pico y casillas, y el aviso `no_pick`. Descartada por el banco: combinaba mochilas, que exigen menos viajes que sectores, con un viaje extra a por el pico | `…-sin-picos-…-mochilas2` |
| Corregir en pausa a mitad de sector: quitar un cofre y poner un servidor equivocado | Válida, 11,80 bloques/s. 15 s sin romper nada y un solo aviso `wrong_server`; corregido, siguió solo y usó el segundo cofre | `2026-12-25-22-05-56-…` |
| Muerte con cuarto seguro, repetida | Válida, 18,05 | `2026-12-25-22-11-05-…` |
| Paredes con 2 mochilas | Válida, 11,16; 22 huecos tapados | `2026-12-25-22-14-58-…` |

## Sin probar en el juego

- Los avisos `no_potions`, `no_food` y `storage_full`; las pociones, la comida y las mochilas distintas de cero en la página.
- Cambiar los accesos o el cuarto seguro en pausa.
- Hacer las correcciones desde la página con workers reales: aquí se usó la misma API; la página se probó con workers simulados.
